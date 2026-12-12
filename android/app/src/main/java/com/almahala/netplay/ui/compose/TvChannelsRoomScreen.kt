package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import java.io.File
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ----------------------------------------------------
// 1. DATA MODELS & ENUMS FOR TV CHANNELS ROOM (100% Identical to Movies & Series)
// ----------------------------------------------------
enum class TvRoomSubTab {
    PLAYER,
    CHAT,
    CAMERAS,
    INTERCOM,
    USERS,
    SETTINGS
}

data class TvRoomChatMessage(
    val id: String,
    val sender: String,
    val text: String,
    val time: String,
    val isMe: Boolean = false,
    val avatarColor: Color = Color(0xFF2563EB),
    val imageUrl: String? = null,
    val audioUrl: String? = null,
    val audioDurationSec: Int = 0
)

data class TvRoomUserItem(
    val id: String,
    val name: String,
    var role: String,
    val isHost: Boolean = false,
    val isOnline: Boolean = true,
    val isSpeaking: Boolean = false,
    val hasCameraActive: Boolean = false,
    val isFrontCamera: Boolean = true,
    val avatarBg: Color = Color(0xFF2563EB),
    val canChangeVideo: Boolean = true,
    val isMutedVoice: Boolean = false,
    val isMutedChat: Boolean = false
)

// ----------------------------------------------------
// 2. MAIN COMPOSABLE: TvChannelsRoomScreen (100% Matching Movies Theme & Design)
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvChannelsRoomScreen(
    roomId: String = "",
    initialStreamUrl: String = "",
    roomTitle: String = "غرفة القنوات",
    roomCode: String = "",
    isStealthMode: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    com.almahala.netplay.AppSettingsManager.EnforceRoomScreenshotProtection()

    // Disable click sound effects globally in room
    val localView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        var prevSound = true
        try {
            prevSound = localView.isSoundEffectsEnabled
            localView.isSoundEffectsEnabled = false
        } catch (_: Throwable) {}
        onDispose {
            try {
                localView.isSoundEffectsEnabled = prevSound
            } catch (_: Throwable) {}
        }
    }

    // Identity and Roles
    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember {
        if (isStealthMode) "مجهول (المطور)" else CloudflareClient.getCurrentUsername(context).ifBlank { "مشاهد المحلة" }
    }
    val isAppOwner = remember { TvChannelsRoomManager.isAppOwner(context) }
    val isHost = remember(roomId, currentUserId, currentUserName, isStealthMode) {
        if (isStealthMode) {
            false
        } else {
            isAppOwner ||
                roomTitle.contains(currentUserName) ||
                roomId.contains(currentUserId) ||
                TvChannelsRoomManager.activeRealRooms.find { it.roomId == roomId }?.let {
                    it.hostId == currentUserId || it.hostName == currentUserName
                } == true
        }
    }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }
    val myRoomScreenshotPref = com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlockState.value

    // Sub-tab selection (PLAYER default)
    var activeSubTab by remember { mutableStateOf(TvRoomSubTab.PLAYER) }
    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }

    // Channel Catalog populated from authentic M3U playlist
    val channelsCatalog = remember { mutableStateListOf<TvChannelItem>() }

    // Active currently playing TV channel (Crash-proof fallback)
    val defaultChannel = remember {
        TvChannelItem(
            id = "empty",
            title = "لا توجد قناة محددة",
            name = "",
            logo = "",
            streamUrl = "",
            category = "قنوات الأدمن"
        )
    }
    var currentChannel by remember(initialStreamUrl) {
        val found = channelsCatalog.find { it.streamUrl == initialStreamUrl }
        mutableStateOf(
            found ?: TvChannelItem(
                id = "m3u_tv_active",
                title = roomTitle.ifBlank { defaultChannel.title },
                name = roomTitle.ifBlank { defaultChannel.name },
                logo = defaultChannel.logo,
                streamUrl = initialStreamUrl.ifBlank { defaultChannel.streamUrl },
                category = "بث فضائي مباشر"
            )
        )
    }

    // Playback and Synchronization States
    var isPlaying by remember { mutableStateOf(true) }
    var videoVolume by remember { mutableFloatStateOf(1.0f) }
    var isMuted by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Instant volume sync to player
    LaunchedEffect(videoVolume) {
        val volInt = (videoVolume * 100).toInt().coerceIn(0, 100)
        webViewRef?.evaluateJavascript(
            "if (typeof setPlayerVolume === 'function') { setPlayerVolume($volInt); }",
            null
        )
    }

    // Search Bar & Modal States
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("الكل") }
    val channelCategories = remember(channelsCatalog.toList()) {
        listOf("الكل") + channelsCatalog.map { it.category }.filter { it.isNotBlank() }.distinct()
    }
    val visibleChannels = remember(channelsCatalog.toList(), searchQuery, selectedCategory) {
        channelsCatalog.filter { channel ->
            (searchQuery.isBlank() || channel.name.contains(searchQuery, ignoreCase = true) || channel.title.contains(searchQuery, ignoreCase = true)) &&
                (selectedCategory == "الكل" || channel.category == selectedCategory)
        }
    }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var isRoomDisposed by remember { mutableStateOf(false) }

    // Walkie-Talkie Intercom State (Real Zego Engine + Loudspeaker)
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }

    // Cameras Configuration & State
    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf<CameraBoxSize>(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf<CameraBoxShape>(CameraBoxShape.ROUNDED) }

    // Dialog & Permission States
    var selectedUserForPermissions by remember { mutableStateOf<TvRoomUserItem?>(null) }

    // Room Participants state (Real authentic users only)
    val roomUsers = remember {
        mutableStateListOf<TvRoomUserItem>().apply {
            if (!isStealthMode) {
                add(
                    TvRoomUserItem(
                        id = currentUserId,
                        name = currentUserName,
                        role = if (isHost) "مضيف الغرفة 👑" else if (isAppOwner) "مالك التطبيق 🛡️" else "مشاهد",
                        isHost = isHost,
                        isOnline = true,
                        isSpeaking = false,
                        hasCameraActive = false,
                        isFrontCamera = true,
                        avatarBg = Color(0xFF2563EB),
                        canChangeVideo = true
                    )
                )
            }
        }
    }

    // Keep camera status in roomUsers updated for local user
    LaunchedEffect(isCameraActive, isFrontCamera, isIntercomTalking) {
        val idx = roomUsers.indexOfFirst { it.id == currentUserId }
        if (idx >= 0) {
            roomUsers[idx] = roomUsers[idx].copy(
                hasCameraActive = isCameraActive,
                isFrontCamera = isFrontCamera,
                isSpeaking = isIntercomTalking
            )
        }
    }

    LaunchedEffect(isNoiseSuppressionEnabled, isEchoCancellationEnabled) {
        ZegoCallManager.setAudioProcessingOptions(
            ans = isNoiseSuppressionEnabled,
            aec = isEchoCancellationEnabled,
            agc = true
        )
    }

    // Live Room Chat Messages State
    val chatMessages = remember {
        mutableStateListOf(
            TvRoomChatMessage("1", "النظام", "مرحباً بك في غرفة $roomTitle! البث الفضائي والصوت متزامن بالكامل ⚡", "الآن", false, Color(0xFF2563EB))
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(chatMessages.size) {
        if (chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(chatMessages.size - 1)
        }
    }

    // Search channels from Cloudflare backend or authentic local M3U
    LaunchedEffect(Unit) {
        CloudflareClient.fetchAdminM3uPlaylists(context) { playlists ->
                playlists.filter { it.id.startsWith("tv_", ignoreCase = true) }.forEach { playlist ->
                    fun addImported(raw: String) {
                        val parsed = parseM3uContent(raw)
                        val mapped = parsed.map { item ->
                            TvChannelItem(
                                id = "admin_${playlist.id}_${item.id}",
                                title = item.name,
                                name = item.name,
                                logo = "",
                                streamUrl = item.streamUrl,
                                category = item.groupTitle.ifBlank { "قنوات الإدارة" }
                            )
                        }
                        if (mapped.isNotEmpty()) {
                            channelsCatalog.removeAll { it.id == "admin_tv_${playlist.id}" || it.id.startsWith("admin_${playlist.id}_") }
                            channelsCatalog.addAll(0, mapped)
                        }
                    }
                    when {
                        playlist.content.isNotBlank() -> addImported(playlist.content)
                        playlist.url.isNotBlank() && playlist.url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".ts") || it.endsWith(".mp4") } -> {
                            val item = TvChannelItem("admin_tv_${playlist.id}", playlist.name, playlist.name, "", playlist.url, "قنوات الإدارة")
                            channelsCatalog.add(0, item)
                        }
                        playlist.url.isNotBlank() -> CloudflareClient.fetchAdminM3uRemoteContent(context, playlist.url) { ok, raw ->
                            if (ok && raw.isNotBlank() && !raw.startsWith("__DIRECT_STREAM__:")) addImported(raw)
                            else if (ok && raw.startsWith("__DIRECT_STREAM__:")) {
                                channelsCatalog.add(0, TvChannelItem("admin_tv_${playlist.id}", playlist.name, playlist.name, "", raw.removePrefix("__DIRECT_STREAM__:"), "قنوات الإدارة"))
                            }
                        }
                    }
                }
            }
    }


    // REAL ZEGO WALKIE-TALKIE AUDIO ROOM INITIALIZATION (unified .trim() identifier)
    val zegoAudioRoomId = remember(roomId) { roomId.trim() }

    // REAL-TIME WEBSOCKET SYNCHRONIZATION CLIENT
    val syncSocket = remember(roomId) {
        MoviesSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            onMovieChangeReceived = { stream, title, poster ->
                currentChannel = TvChannelItem(
                    id = "synced_${System.currentTimeMillis()}",
                    title = title.ifBlank { "قناة فضائية متزامنة" },
                    name = title.ifBlank { "قناة فضائية" },
                    logo = poster.ifBlank { defaultChannel.logo },
                    streamUrl = stream,
                    category = "بث متزامن"
                )
                isPlaying = true
                webViewRef?.evaluateJavascript(
                    "if (typeof loadStream === 'function') { loadStream('$stream'); }",
                    null
                )
                Toast.makeText(context, "تم تغيير القناة للغرفة: ${title.take(30)} 📺", Toast.LENGTH_SHORT).show()
            },
            onPlaybackStateReceived = { playState, _ ->
                if (playState && !isPlaying) {
                    isPlaying = true
                    webViewRef?.evaluateJavascript("if (typeof playVideo === 'function') { playVideo(); }", null)
                } else if (!playState && isPlaying) {
                    isPlaying = false
                    webViewRef?.evaluateJavascript("if (typeof pauseVideo === 'function') { pauseVideo(); }", null)
                }
            },
            onChatMessageReceived = { newMsg ->
                if (newMsg.text.startsWith("[IMAGE]:")) {
                    val imgUri = newMsg.text.removePrefix("[IMAGE]:")
                    chatMessages.add(TvRoomChatMessage(newMsg.id, newMsg.sender, "📷 صورة", newMsg.time, newMsg.isMe, newMsg.avatarColor, imageUrl = imgUri))
                } else if (newMsg.text.startsWith("[AUDIO]:")) {
                    val rawAudio = newMsg.text.removePrefix("[AUDIO]:")
                    val parts = rawAudio.split("|")
                    val aUrl = parts.getOrNull(0).orEmpty()
                    val aDur = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    chatMessages.add(
                        TvRoomChatMessage(
                            id = newMsg.id,
                            sender = newMsg.sender,
                            text = "🎤 رسالة صوتية",
                            time = newMsg.time,
                            isMe = newMsg.isMe,
                            avatarColor = newMsg.avatarColor,
                            audioUrl = aUrl,
                            audioDurationSec = aDur
                        )
                    )
                } else {
                    chatMessages.add(TvRoomChatMessage(newMsg.id, newMsg.sender, newMsg.text, newMsg.time, newMsg.isMe, newMsg.avatarColor))
                }
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                    client.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                    client.broadcastRoomPrivacyState(com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastMovieChange(currentChannel.streamUrl, currentChannel.title, currentChannel.logo)
                        client.broadcastPlaybackState(isPlaying, 0f)
                    }
                }
            },
            onMemberActionReceived = { targetId, action ->
                if (targetId == currentUserId && !isStealthMode) {
                    when (action) {
                        "KICK" -> {
                            Toast.makeText(context, "تم إخراجك من الغرفة بواسطة المشرف", Toast.LENGTH_LONG).show()
                            onBack()
                        }
                        "MUTE_VOICE" -> {
                            isIntercomTalking = false
                            ZegoCallManager.stopPublishingAudio()
                            ZegoCallManager.setMicrophoneMute(true)
                            RealVoipEngine.setMute(true)
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                            Toast.makeText(context, "تم كتم صوت المايكروفون الخاص بك من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
                        }
                        "UNMUTE_VOICE" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                            Toast.makeText(context, "تم رفع الكتم عن المايكروفون الخاص بك 🎙️", Toast.LENGTH_SHORT).show()
                        }
                        "ALLOW_VIDEO" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            Toast.makeText(context, "منحك المشرف صلاحية تبديل القنوات 📺", Toast.LENGTH_SHORT).show()
                        }
                        "RESTRICT_VIDEO" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            Toast.makeText(context, "تم تقييد صلاحية تبديل القنوات 🔒", Toast.LENGTH_SHORT).show()
                        }
                        "SET_MODERATOR" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            Toast.makeText(context, "تمت ترقيتك إلى مشرف الغرفة 🛡️", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onVoiceStateReceived = { uId, uName, isTalking ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    val idx = roomUsers.indexOfFirst { it.id == uId }
                    if (idx >= 0) {
                        roomUsers[idx] = roomUsers[idx].copy(isSpeaking = isTalking)
                    } else {
                        roomUsers.add(TvRoomUserItem(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد", isSpeaking = isTalking))
                    }
                }
            },
            onCameraStateReceived = { uId, uName, isCamActive, isFront ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    val idx = roomUsers.indexOfFirst { it.id == uId }
                    if (idx >= 0) {
                        roomUsers[idx] = roomUsers[idx].copy(hasCameraActive = isCamActive, isFrontCamera = isFront)
                    } else {
                        roomUsers.add(TvRoomUserItem(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد", hasCameraActive = isCamActive, isFrontCamera = isFront))
                    }
                }
            },
            onPresenceReceived = { uId, uName, status ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    if (status == "offline") {
                        roomUsers.removeAll { it.id == uId }
                        remoteProtectedRoomUsers.remove(uId)
                        com.almahala.netplay.AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.values.any { it })
                    } else if (roomUsers.none { it.id == uId }) {
                        roomUsers.add(TvRoomUserItem(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد"))
                    }
                }
            },
            onMemberHelloReceived = { uId, uName, role, hasCam, isFront, isTalking ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    val idx = roomUsers.indexOfFirst { it.id == uId }
                    if (idx >= 0) {
                        roomUsers[idx] = roomUsers[idx].copy(
                            name = uName.ifBlank { roomUsers[idx].name },
                            role = role,
                            hasCameraActive = hasCam,
                            isFrontCamera = isFront,
                            isSpeaking = isTalking
                        )
                    } else {
                        roomUsers.add(
                            TvRoomUserItem(
                                id = uId,
                                name = uName.ifBlank { "مشاهد" },
                                role = role,
                                isHost = role.contains("مضيف"),
                                isSpeaking = isTalking,
                                hasCameraActive = hasCam,
                                isFrontCamera = isFront
                            )
                        )
                    }
                }
            },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    if (preventShot) remoteProtectedRoomUsers[uId] = true else remoteProtectedRoomUsers.remove(uId)
                    com.almahala.netplay.AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.values.any { it })
                }
            },
            onRoomClosed = {
                if (!isRoomDisposed) {
                    isRoomDisposed = true
                    Toast.makeText(context, "تم حذف وإغلاق الغرفة من قبل الإدارة أو المضيف", Toast.LENGTH_LONG).show()
                    try {
                        ZegoCallManager.stopWatchPartyCamera()
                        ZegoCallManager.stopPublishingAudio()
                        ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                        RealVoipEngine.stopVoipSession(context.applicationContext)
                    } catch (_: Throwable) {}
                    onBack()
                }
            }
        )
    }

    LaunchedEffect(myRoomScreenshotPref, isStealthMode) {
        if (!isStealthMode) {
            syncSocket.broadcastRoomPrivacyState(myRoomScreenshotPref)
        }
    }

    // Permission launchers
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Log.d("TvChannelsRoomScreen", "[ANDROID-PERM] cameraPermissionLauncher result: granted=$isGranted")
        if (isStealthMode) {
            isCameraActive = false
            return@rememberLauncherForActivityResult
        }
        if (isGranted) {
            isCameraActive = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
            Toast.makeText(context, "تم تفعيل الكاميرا 📹", Toast.LENGTH_SHORT).show()
        } else {
            Log.e("TvChannelsRoomScreen", "[ANDROID-PERM] CAMERA permission denied in TvChannelsRoomScreen")
            Toast.makeText(context, "يرجى منح إذن الكاميرا للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Log.d("TvChannelsRoomScreen", "[ANDROID-PERM] audioPermissionLauncher result: granted=$isGranted")
        if (isStealthMode) {
            isIntercomTalking = false
            return@rememberLauncherForActivityResult
        }
        if (isGranted) {
            isIntercomTalking = true
            ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
            ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, true)
            ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            syncSocket.broadcastVoiceState(true)
            Toast.makeText(context, "تم تشغيل المايكروفون 🎙️", Toast.LENGTH_SHORT).show()
        } else {
            Log.e("TvChannelsRoomScreen", "[ANDROID-PERM] RECORD_AUDIO permission denied in TvChannelsRoomScreen")
            Toast.makeText(context, "يرجى منح إذن المايكروفون للتحدث 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(isRecordingAudioNote) {
        if (isRecordingAudioNote) {
            while (isRecordingAudioNote) {
                delay(1000L)
                if (isRecordingAudioNote) audioRecordSeconds++
            }
        }
    }

    fun stopRoomAudioNoteRecording(send: Boolean) {
        val rec = roomMediaRecorder
        val outFile = roomAudioFile
        val dur = audioRecordSeconds.coerceAtLeast(1)
        roomMediaRecorder = null
        isRecordingAudioNote = false
        audioRecordSeconds = 0
        try { rec?.stop() } catch (_: Exception) {}
        try {
            rec?.reset()
            rec?.release()
        } catch (_: Exception) {}

        if (send && outFile != null && outFile.exists() && outFile.length() > 512L) {
            isSendingAudioNote = true
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = outFile.readBytes()
                    val fileName = "tv_voice_${System.currentTimeMillis()}.m4a"
                    CloudflareClient.uploadMediaFile(context, bytes, fileName, "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(
                                    TvRoomChatMessage(
                                        id = "tvm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
                                        sender = currentUserName,
                                        text = "🎤 رسالة صوتية",
                                        time = "الآن",
                                        isMe = true,
                                        avatarColor = Color(0xFF2563EB),
                                        audioUrl = r2Url,
                                        audioDurationSec = dur
                                    )
                                )
                                syncSocket.broadcastChatMessage("[AUDIO]:$r2Url|$dur")
                            } else {
                                Toast.makeText(context, "تعذر رفع البصمة الصوتية", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        isSendingAudioNote = false
                        Toast.makeText(context, "تعذر إرسال البصمة الصوتية", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    try { outFile.delete() } catch (_: Exception) {}
                }
            }
        } else {
            try { outFile?.delete() } catch (_: Exception) {}
            if (send) {
                Toast.makeText(context, "التسجيل الصوتي قصير جداً", Toast.LENGTH_SHORT).show()
            }
        }
        roomAudioFile = null
    }

    fun startRoomAudioNoteRecording() {
        if (isRecordingAudioNote || isStealthMode) return
        if (isIntercomTalking) {
            isIntercomTalking = false
            try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false)
        }
        try {
            val dir = File(context.cacheDir, "room_voice_notes").apply { mkdirs() }
            val outFile = File(dir, "tv_voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96000)
                setAudioSamplingRate(44100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            roomMediaRecorder = recorder
            roomAudioFile = outFile
            audioRecordSeconds = 0
            isRecordingAudioNote = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        } catch (_: Exception) {
            try { roomMediaRecorder?.release() } catch (_: Exception) {}
            roomMediaRecorder = null
            roomAudioFile = null
            isRecordingAudioNote = false
            Toast.makeText(context, "تعذر تشغيل الميكروفون للتسجيل", Toast.LENGTH_SHORT).show()
        }
    }

    val voiceNotePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startRoomAudioNoteRecording()
        } else {
            Toast.makeText(context, "يرجى منح إذن الميكروفون لتسجيل البصمة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleCameraWithPermission() {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "tv",
                eventTag = if (isCameraActive) "CAM_OFF_TAP_TV" else "CAM_ON_TAP_TV",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
        if (isStealthMode) {
            isCameraActive = false
            Toast.makeText(context, "وضع التخفي مفعّل: الكاميرا معطلة للبقاء مخفياً 👻", Toast.LENGTH_SHORT).show()
            return
        }
        if (isCameraActive) {
            isCameraActive = false
            ZegoCallManager.stopWatchPartyCamera()
            syncSocket.broadcastCameraState(false, isFrontCamera)
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                isCameraActive = true
                ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
                syncSocket.broadcastCameraState(true, isFrontCamera)
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun toggleIntercomWithPermission() {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "tv",
                eventTag = if (isIntercomTalking) "MIC_OFF_TAP_TV" else "MIC_ON_TAP_TV",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
        if (isStealthMode) {
            isIntercomTalking = false
            Toast.makeText(context, "وضع التخفي مفعّل: أنت تستمع بصمت كامل بدون الظهور للجميع 👻", Toast.LENGTH_SHORT).show()
            return
        }
        val myUser = roomUsers.find { it.id == currentUserId }
        if (myUser?.isMutedVoice == true && !isIntercomTalking) {
            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
            return
        }
        if (isIntercomTalking) {
            isIntercomTalking = false
            ZegoCallManager.stopPublishingAudio()
            syncSocket.broadcastVoiceState(false)
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                isIntercomTalking = true
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, true)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
                syncSocket.broadcastVoiceState(true)
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Image Picker for Chat
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (isStealthMode) return@rememberLauncherForActivityResult
        if (uri != null) {
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        CloudflareClient.uploadMediaFile(context, bytes, "tv_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                            coroutineScope.launch(Dispatchers.Main) {
                                if (ok && !r2Url.isNullOrBlank()) {
                                    val imgMsg = TvRoomChatMessage(
                                        id = System.currentTimeMillis().toString(),
                                        sender = currentUserName,
                                        text = "📷 صورة",
                                        time = "الآن",
                                        isMe = true,
                                        avatarColor = Color(0xFF2563EB),
                                        imageUrl = r2Url
                                    )
                                    chatMessages.add(imgMsg)
                                    syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                                } else {
                                    Toast.makeText(context, "تعذر رفع الصورة", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    // Teardown Zego + WebSocket cleanly when leaving TV Room
    DisposableEffect(roomId, zegoAudioRoomId) {
        onDispose {
            try {
                remoteProtectedRoomUsers.clear()
                com.almahala.netplay.AppSettingsManager.setRemoteRoomProtection(context, false)
                try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
                try { roomMediaRecorder?.release() } catch (_: Throwable) {}
                roomMediaRecorder = null
                syncSocket.disconnect()
                ZegoCallManager.stopWatchPartyCamera()
                ZegoCallManager.stopPublishingAudio()
                ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                RealVoipEngine.stopVoipSession(context.applicationContext)
            } catch (_: Throwable) {}
        }
    }

    var roomPermissionsReady by remember(roomId) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val roomEntryPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        roomPermissionsReady = true
        try {
            ZegoCallManager.reportRoomPermissionsTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "tv"
            )
        } catch (_: Throwable) {}
    }

    LaunchedEffect(roomId) {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "tv",
                eventTag = "ROOM_ENTER_TV",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !hasCam) {
            roomEntryPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CAMERA
                )
            )
        } else {
            roomPermissionsReady = true
        }
    }

    LaunchedEffect(zegoAudioRoomId, roomPermissionsReady) {
        if (!roomPermissionsReady) return@LaunchedEffect
        try {
            ZegoCallManager.joinWatchParty(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                isStealthMode = isStealthMode,
                roomType = "tv"
            )
        } catch (_: Throwable) {}
    }

    // Connect WebSocket and fetch authoritative initial state
    LaunchedEffect(roomId) {
        try {
            syncSocket.connect()
            TvChannelsRoomManager.getRoomLatest(context, roomId) { latestRoom: PublicTvRoom? ->
                if (latestRoom != null && latestRoom.streamUrl.isNotBlank()) {
                    currentChannel = TvChannelItem(
                        id = "synced_${System.currentTimeMillis()}",
                        title = latestRoom.currentChannelTitle.ifBlank { latestRoom.title },
                        name = latestRoom.currentChannelTitle.ifBlank { latestRoom.title },
                        logo = latestRoom.logoUrl.ifBlank { defaultChannel.logo },
                        streamUrl = latestRoom.streamUrl,
                        category = "بث فضائي متزامن"
                    )
                }
            }
            if (!isStealthMode) {
                delay(350)
                val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                syncSocket.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                syncSocket.broadcastRoomPrivacyState(com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context))
            }
        } catch (_: Exception) {}
    }

    // Play/Pause & Channel Switch Handler
    fun playSelectedChannel(channel: TvChannelItem) {
        val myUser = roomUsers.find { it.id == currentUserId }
        val canControl = isHost || isAppOwner || (myUser?.canChangeVideo == true) || roomUsers.size <= 1
        if (!canControl) {
            Toast.makeText(context, "التبديل مخصص للمشرفين، تم التغيير محلياً لك 📺", Toast.LENGTH_SHORT).show()
            currentChannel = channel
            isPlaying = true
            webViewRef?.evaluateJavascript("if (typeof loadStream === 'function') { loadStream('${channel.streamUrl}'); }", null)
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        currentChannel = channel
        isPlaying = true

        val jsCmd = "if (typeof loadStream === 'function') { loadStream('${channel.streamUrl}'); }"
        webViewRef?.evaluateJavascript(jsCmd, null)

        TvChannelsRoomManager.updateRoomChannel(context, roomId, channel.streamUrl, channel.title, channel.logo)
        syncSocket.broadcastMovieChange(channel.streamUrl, channel.title, channel.logo)
        syncSocket.broadcastPlaybackState(true, 0f)
        Toast.makeText(context, "جاري بث: ${channel.title.take(35)}... 📺", Toast.LENGTH_SHORT).show()
    }

    fun togglePlayback() {
        val myUser = roomUsers.find { it.id == currentUserId }
        val canControl = isHost || isAppOwner || (myUser?.canChangeVideo == true) || roomUsers.size <= 1
        if (!canControl) {
            Toast.makeText(context, "التحكم في البث مخصص للمشرفين 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val nextPlay = !isPlaying
        isPlaying = nextPlay
        if (nextPlay) {
            webViewRef?.evaluateJavascript("if (typeof playVideo === 'function') { playVideo(); }", null)
        } else {
            webViewRef?.evaluateJavascript("if (typeof pauseVideo === 'function') { pauseVideo(); }", null)
        }
        syncSocket.broadcastPlaybackState(nextPlay, 0f)
    }

    // Camera box shape converter
    val activeBoxShape = when (cameraBoxShape) {
        CameraBoxShape.ROUNDED -> RoundedCornerShape(12.dp)
        CameraBoxShape.SQUARE -> RoundedCornerShape(2.dp)
        CameraBoxShape.CIRCLE -> CircleShape
    }

    // Full RTL Root Layout matching Movies & Series Screen
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(getAppScreenBackground())
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val isDark = isAppInDarkTheme()


                // Unified compact room header matching the YouTube watch-room design.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = roomTitle,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Surface(
                        onClick = { isExitConfirmDialogOpen = true },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isDark) DarkSurface else Color(0xFFEFF6FF),
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Logout,
                                contentDescription = "خروج من الغرفة",
                                tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                                modifier = Modifier.size(13.5.dp)
                            )
                            Text(
                                text = "خروج",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E3A8A)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // ====================================================
                // 1. DEDICATED TOP VIDEO PLAYER BOX (265dp, Framed & Clean, Identical to Movies)
                // ====================================================
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .height(212.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)
                        .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            try {
                                WebView(ctx).apply {
                                    try {
                                        val cookieMgr = CookieManager.getInstance()
                                        cookieMgr.setAcceptCookie(true)
                                        cookieMgr.setAcceptThirdPartyCookies(this, true)
                                    } catch (_: Throwable) {}
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        mediaPlaybackRequiresUserGesture = false
                                        loadWithOverviewMode = true
                                        useWideViewPort = true
                                        allowContentAccess = true
                                        allowFileAccess = true
                                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                        cacheMode = WebSettings.LOAD_DEFAULT
                                        userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onPermissionRequest(request: PermissionRequest?) {
                                            if (request == null) return
                                            val res = request.resources ?: emptyArray()
                                            val needsAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                            val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                                            val hasAudio = !needsAudio || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                            val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                            Log.d("TvChannelsRoomScreen", "[ANDROID-PERM] WebChromeClient.onPermissionRequest res=${res.joinToString()} granted=${hasAudio && hasVideo}")
                                            if (hasAudio && hasVideo) request.grant(res) else request.deny()
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                                    }
                                    webViewRef = this

                                    val initialUrl = currentChannel.streamUrl
                                    val initialVolPercent = (videoVolume * 100).toInt()
                                    val playerHtml = """
                                        <!DOCTYPE html>
                                        <html lang="ar">
                                        <head>
                                            <meta charset="utf-8">
                                            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                                            <style>
                                                * { margin: 0; padding: 0; box-sizing: border-box; }
                                                html, body {
                                                    width: 100%;
                                                    height: 100%;
                                                    background: #000000;
                                                    overflow: hidden;
                                                    display: flex;
                                                    align-items: center;
                                                    justify-content: center;
                                                }
                                                #player-container {
                                                    width: 100%;
                                                    height: 100%;
                                                    position: relative;
                                                    overflow: hidden;
                                                    background: #000000;
                                                }
                                                video {
                                                    width: 100% !important;
                                                    height: 100% !important;
                                                    object-fit: contain !important;
                                                    background: #000000;
                                                    transform: none !important;
                                                }
                                                #touch-shield {
                                                    position: absolute;
                                                    top: 0; left: 0;
                                                    width: 100%; height: 100%;
                                                    z-index: 10;
                                                    background: transparent;
                                                    pointer-events: none;
                                                }
                                            </style>
                                        </head>
                                        <body>
                                            <div id="player-container">
                                                <video id="video-player" playsinline autoplay webkit-playsinline></video>
                                                <div id="touch-shield"></div>
                                            </div>
                                            <script>
                                                // Continuous Background Playback: Prevent stream pausing on app minimize or switching apps
                                                try {
                                                    Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                                                    Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                                                    document.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
                                                    window.addEventListener('blur', function(e) { e.stopImmediatePropagation(); }, true);
                                                    window.addEventListener('pagehide', function(e) { e.stopImmediatePropagation(); }, true);
                                                } catch(e) {}
                                            </script>
                                            <script src="https://cdn.jsdelivr.net/npm/hls.js@latest"></script>
                                            <script src="https://cdn.jsdelivr.net/npm/mpegts.js@1.7.3/dist/mpegts.min.js"></script>
                                            <script>
                                                var video = document.getElementById('video-player');
                                                var hls = null;
                                                var mpegtsPlayer = null;
                                                var currentUrl = '$initialUrl';
                                                var pendingVolume = $initialVolPercent;

                                                function loadStream(url) {
                                                    if (!url) return;
                                                    currentUrl = url;
                                                    try {
                                                        if (hls) { hls.destroy(); hls = null; }
                                                        if (mpegtsPlayer) { mpegtsPlayer.destroy(); mpegtsPlayer = null; }
                                                        var cleanUrl = url.toLowerCase().split('?')[0].split('#')[0];
                                                        if ((cleanUrl.endsWith('.ts') || cleanUrl.endsWith('.m2ts')) && typeof mpegts !== 'undefined' && mpegts.isSupported()) {
                                                            mpegtsPlayer = mpegts.createPlayer({ type: 'mpegts', isLive: true, url: url });
                                                            mpegtsPlayer.attachMediaElement(video);
                                                            mpegtsPlayer.load();
                                                            mpegtsPlayer.play();
                                                        } else if (cleanUrl.indexOf('.m3u8') !== -1 && typeof Hls !== 'undefined' && Hls.isSupported()) {
                                                            hls = new Hls({
                                                                enableWorker: true,
                                                                lowLatencyMode: true,
                                                                backBufferLength: 90
                                                            });
                                                            hls.loadSource(url);
                                                            hls.attachMedia(video);
                                                            hls.on(Hls.Events.MANIFEST_PARSED, function() {
                                                                video.play().catch(function(){});
                                                            });
                                                        } else {
                                                            video.src = url;
                                                            video.load();
                                                            video.play().catch(function(){});
                                                        }
                                                    } catch(e) {}
                                                }

                                                function playVideo() {
                                                    try { video.play(); } catch(e) {}
                                                }

                                                function pauseVideo() {
                                                    try { video.pause(); } catch(e) {}
                                                }

                                                function setPlayerVolume(vol) {
                                                    try {
                                                        if (video) {
                                                            video.volume = vol / 100.0;
                                                            video.muted = (vol <= 0);
                                                        }
                                                    } catch(e) {}
                                                }

                                                if (currentUrl) {
                                                    loadStream(currentUrl);
                                                    setPlayerVolume(pendingVolume);
                                                }
                                            </script>
                                        </body>
                                        </html>
                                    """.trimIndent()
                                    loadDataWithBaseURL(null, playerHtml, "text/html", "UTF-8", null)
                                }
                            } catch (_: Throwable) {
                                android.view.View(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                }
                            }
                        },
                        update = { webView ->
                            if (webView is WebView && webViewRef == null) {
                                webViewRef = webView
                            }
                        },
                        onRelease = { view ->
                            try {
                                (view as? WebView)?.destroy()
                            } catch (_: Throwable) {}
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (currentChannel.streamUrl.isBlank()) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color(0xB3000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Icon(Icons.Default.Tv, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(38.dp))
                                Text("بانتظار اختيار قناة", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                Text("اختر قناة من مربعات المكتبة أدناه", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = Color(0xFFCBD5E1))
                            }
                        }
                    }

                    // Overlaid Top Bar (Back, Title, Code, Viewers)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xCC000000), Color.Transparent)
                                )
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { isExitConfirmDialogOpen = true },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "رجوع",
                                tint = Color.White
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = currentChannel.title,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$roomCode • $roomTitle",
                                fontSize = 9.sp,
                                color = Color(0xFF94A3B8),
                                maxLines = 1
                            )
                        }

                        // Live Badge
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xCCDC2626),
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(Color.White, CircleShape)
                                )
                                Text(
                                    text = "مباشر",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    // Overlaid Bottom Bar (Play/Pause, Volume, Fullscreen)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0xCC000000))
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconButton(
                                onClick = { togglePlayback() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "إيقاف" else "تشغيل",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    isMuted = !isMuted
                                    val targetVol = if (isMuted) 0.0f else 1.0f
                                    videoVolume = targetVol
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = if (isMuted || videoVolume <= 0f) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    contentDescription = "كتم/تشغيل الصوت",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Text(
                                text = currentChannel.category,
                                fontSize = 10.sp,
                                color = Color(0xFFE2E8F0),
                                fontWeight = FontWeight.Medium
                            )
                        }

                        // Participants counter
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x801E293B)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.People,
                                    contentDescription = null,
                                    tint = Color(0xFF93C5FD),
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "${roomUsers.size} مشاهدين",
                                    fontSize = 10.sp,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // ====================================================
                // 2. SUB-TABS DOCK BAR (Slim, Identical to Movies Room)
                // ====================================================
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = if (isDark) DarkSurface else Color.White,
                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 1. Catalog / Channels
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.LiveTv,
                                label = "القنوات",
                                isActive = activeSubTab == TvRoomSubTab.PLAYER,
                                isDark = isDark,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.PLAYER
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }

                        // 2. Chat
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.ChatBubbleOutline,
                                label = "الدردشة",
                                isActive = activeSubTab == TvRoomSubTab.CHAT,
                                isDark = isDark,
                                badgeCount = if (activeSubTab != TvRoomSubTab.CHAT) chatMessages.size else 0,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.CHAT
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }

                        // 3. Cameras
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.Videocam,
                                label = "الكاميرات",
                                isActive = activeSubTab == TvRoomSubTab.CAMERAS,
                                isDark = isDark,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.CAMERAS
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }

                        // 4. Intercom / Walkie-Talkie
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.Mic,
                                label = "النداء",
                                isActive = activeSubTab == TvRoomSubTab.INTERCOM,
                                isDark = isDark,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.INTERCOM
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }

                        // 5. Users
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.PeopleOutline,
                                label = "الأعضاء",
                                isActive = activeSubTab == TvRoomSubTab.USERS,
                                isDark = isDark,
                                badgeCount = roomUsers.size,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.USERS
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }

                        // 6. Settings
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            TvDockIconButton(
                                icon = Icons.Default.Settings,
                                label = "الإعدادات",
                                isActive = activeSubTab == TvRoomSubTab.SETTINGS,
                                isDark = isDark,
                                onClick = {
                                    activeSubTab = TvRoomSubTab.SETTINGS
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // ====================================================
                // 3. SUB-TAB VIEW CONTENT (100% Matching Movies Room)
                // ====================================================
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (activeSubTab) {
                        // ----------------------------------------------------
                        // 3A. CHANNELS CATALOG SUB-VIEW
                        // ----------------------------------------------------
                        TvRoomSubTab.PLAYER -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Search Input Field
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = {
                                        Text(
                                            "ابحث في القنوات التلفزيونية والرياضية...",
                                            fontSize = 11.sp,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF94A3B8)
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = null,
                                            tint = Color(0xFF2563EB),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "مسح",
                                                    tint = Color(0xFF94A3B8),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = if (isDark) DarkSurface else Color.White,
                                        unfocusedContainerColor = if (isDark) DarkSurface else Color.White,
                                        focusedBorderColor = Color(0xFF2563EB),
                                        unfocusedBorderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0),
                                        focusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                        unfocusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(46.dp)
                                )

                                // Category Filter Chips
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(channelCategories) { cat ->
                                        val isSelected = cat == selectedCategory
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = if (isSelected) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color(0xFFF1F5F9)),
                                            border = BorderStroke(1.dp, if (isSelected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0))),
                                            modifier = Modifier.clickable {
                                                selectedCategory = cat
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        ) {
                                            Text(
                                                text = cat,
                                                fontSize = 11.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                color = if (isSelected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF475569)),
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }

                                // Admin-managed TV channels displayed as square cards.
                                if (visibleChannels.isEmpty()) {
                                    Box(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Icon(Icons.Default.Tv, contentDescription = null, tint = if (isDark) DarkTextSecondary else Color(0xFF94A3B8), modifier = Modifier.size(34.dp))
                                            Text(
                                                text = if (channelsCatalog.isEmpty()) "لا توجد قنوات مضافة حالياً" else "لا توجد قنوات تطابق البحث",
                                                fontSize = 12.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                            )
                                            Text(
                                                text = "تتم إضافة القنوات حصرياً من تطبيق الأدمن عبر ملفات M3U.",
                                                fontSize = 10.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextSecondary else Color(0xFF94A3B8),
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                } else {
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(minSize = 116.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        contentPadding = PaddingValues(bottom = 10.dp)
                                    ) {
                                        gridItems(visibleChannels, key = { it.id }) { channel ->
                                            val isCurrent = channel.streamUrl == currentChannel.streamUrl
                                            Surface(
                                                onClick = { playSelectedChannel(channel) },
                                                shape = RoundedCornerShape(15.dp),
                                                color = if (isCurrent) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.6f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                                                border = BorderStroke(1.dp, if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    Box(
                                                        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                                                            .clip(RoundedCornerShape(10.dp)).background(if (isDark) Color(0xFF0F172A) else Color(0xFFE2E8F0)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        if (channel.logo.isNotBlank()) {
                                                            AsyncImage(
                                                                model = channel.logo,
                                                                contentDescription = channel.title,
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                        } else {
                                                            Icon(Icons.Default.Tv, contentDescription = null, tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB), modifier = Modifier.size(30.dp))
                                                        }
                                                        Surface(
                                                            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp),
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = Color(0xCC0F172A)
                                                        ) {
                                                            Text("مباشر", fontSize = 9.sp, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                                                        }
                                                        Icon(
                                                            imageVector = if (isCurrent) Icons.Default.Equalizer else Icons.Default.PlayCircle,
                                                            contentDescription = if (isCurrent) "مشغل الآن" else "تشغيل",
                                                            tint = Color.White,
                                                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = channel.name.ifBlank { channel.title },
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                    )
                                                    Text(
                                                        text = channel.category,
                                                        fontSize = 9.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 3B. CHAT SUB-VIEW (RTL, Bubbles, Images)
                        // ----------------------------------------------------
                        TvRoomSubTab.CHAT -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .imePadding()
                            ) {
                                LazyColumn(
                                    state = chatListState,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(chatMessages, key = { it.id }) { msg ->
                                        if (msg.sender == "النظام") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isDark) Color(0xFF131B2E) else Color(0xFFF8FAFC),
                                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Info,
                                                            contentDescription = null,
                                                            tint = Color(0xFF2563EB),
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                        Text(
                                                            text = msg.text,
                                                            fontSize = 10.sp,
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF475569)
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                                horizontalArrangement = if (msg.isMe) Arrangement.Start else Arrangement.End
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(
                                                        topStart = 14.dp,
                                                        topEnd = 14.dp,
                                                        bottomStart = if (msg.isMe) 14.dp else 3.dp,
                                                        bottomEnd = if (msg.isMe) 3.dp else 14.dp
                                                    ),
                                                    color = if (msg.isMe) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                                    border = BorderStroke(
                                                        width = if (msg.imageUrl != null) 0.5.dp else 1.dp,
                                                        color = if (msg.isMe) Color(0xFF1D4ED8) else (if (isDark) DarkBorder else Color(0xFFE2E8F0))
                                                    ),
                                                    shadowElevation = 0.5.dp,
                                                    modifier = Modifier.widthIn(max = 280.dp)
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(
                                                            horizontal = if (msg.imageUrl != null) 3.dp else 10.dp,
                                                            vertical = if (msg.imageUrl != null) 3.dp else 6.dp
                                                        )
                                                    ) {
                                                        if (!msg.isMe) {
                                                            Text(
                                                                text = msg.sender,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = Color(0xFF2563EB),
                                                                modifier = Modifier.padding(bottom = 2.dp)
                                                            )
                                                        }
                                                        if (msg.imageUrl != null) {
                                                            AsyncImage(
                                                                model = msg.imageUrl,
                                                                contentDescription = "صورة",
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .height(160.dp)
                                                                    .clip(RoundedCornerShape(10.dp))
                                                            )
                                                            Text(
                                                                text = msg.time,
                                                                fontSize = 8.sp,
                                                                color = if (msg.isMe) Color(0xFFDBEAFE) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)),
                                                                modifier = Modifier.align(Alignment.End).padding(top = 2.dp)
                                                            )
                                                        } else if (!msg.audioUrl.isNullOrBlank()) {
                                                            TvRoomVoiceBubble(
                                                                audioUrl = msg.audioUrl,
                                                                durationSec = msg.audioDurationSec,
                                                                isMe = msg.isMe,
                                                                timeStr = msg.time,
                                                                isDark = isDark
                                                            )
                                                        } else {
                                                            Text(
                                                                text = msg.text,
                                                                fontSize = 12.sp,
                                                                color = if (msg.isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                            )
                                                            Text(
                                                                text = msg.time,
                                                                fontSize = 8.sp,
                                                                color = if (msg.isMe) Color(0xFFDBEAFE) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)),
                                                                modifier = Modifier.align(Alignment.End).padding(top = 2.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Chat Input Bar
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val myChatUser = roomUsers.find { it.id == currentUserId }
                                    val isChatMuted = isStealthMode || (myChatUser?.isMutedChat == true)

                                    if (isRecordingAudioNote) {
                                        IconButton(
                                            onClick = { stopRoomAudioNoteRecording(false) },
                                            modifier = Modifier
                                                .size(40.dp)
                                                .background(Color(0xFFFEE2E2), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = "إلغاء البصمة",
                                                tint = Color(0xFFDC2626),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(9.dp)
                                                    .background(Color(0xFFEF4444), CircleShape)
                                            )
                                            val recMin = audioRecordSeconds / 60
                                            val recSec = audioRecordSeconds % 60
                                            Text(
                                                text = "تسجيل بصمة... %02d:%02d".format(recMin, recSec),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDC2626)
                                            )
                                        }
                                        IconButton(
                                            onClick = { stopRoomAudioNoteRecording(true) },
                                            modifier = Modifier
                                                .size(40.dp)
                                                .background(Color(0xFF2563EB), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Send,
                                                contentDescription = "إرسال البصمة",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                if (isStealthMode) {
                                                    Toast.makeText(context, "وضع التخفي مفعّل: لا يمكنك إرسال صور 👻", Toast.LENGTH_SHORT).show()
                                                } else if (isChatMuted) {
                                                    Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    imagePickerLauncher.launch("image/*")
                                                }
                                            },
                                            modifier = Modifier
                                                .size(38.dp)
                                                .background(if (isDark) DarkSurface else Color.White, CircleShape)
                                                .border(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Image,
                                                contentDescription = "إرسال صورة",
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }

                                        if (isSendingAudioNote) {
                                            Box(
                                                modifier = Modifier.size(38.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color(0xFF10B981)
                                                )
                                            }
                                        } else {
                                            IconButton(
                                                onClick = {
                                                    if (isStealthMode) {
                                                        Toast.makeText(context, "وضع التخفي مفعّل: لا يمكنك التسجيل 👻", Toast.LENGTH_SHORT).show()
                                                    } else if (isChatMuted) {
                                                        Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                                        if (hasMic) {
                                                            startRoomAudioNoteRecording()
                                                        } else {
                                                            voiceNotePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .background(if (isDark) DarkSurface else Color(0xFFECFDF5), CircleShape)
                                                    .border(1.dp, if (isDark) DarkBorder else Color(0xFFA7F3D0), CircleShape)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.GraphicEq,
                                                    contentDescription = "بصمة صوتية",
                                                    tint = Color(0xFF10B981),
                                                    modifier = Modifier.size(19.dp)
                                                )
                                            }
                                        }

                                        OutlinedTextField(
                                            value = chatInputText,
                                            onValueChange = { chatInputText = it },
                                            enabled = !isChatMuted,
                                            placeholder = {
                                                Text(
                                                    if (isStealthMode) "وضع التخفي: المشاهدة فقط 👻" else if (isChatMuted) "تم تقييد الدردشة لك 🔇" else "اكتب رسالة للمتواجدين...",
                                                    fontSize = 11.sp,
                                                    color = if (isDark) DarkTextSecondary else Color(0xFF94A3B8)
                                                )
                                            },
                                            singleLine = true,
                                            shape = RoundedCornerShape(20.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedContainerColor = if (isDark) DarkSurface else Color.White,
                                                unfocusedContainerColor = if (isDark) DarkSurface else Color.White,
                                                focusedBorderColor = Color(0xFF2563EB),
                                                unfocusedBorderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0),
                                                focusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                unfocusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                        )

                                        if (!isChatMuted) {
                                            IconButton(
                                                onClick = {
                                                    val t = chatInputText.trim()
                                                    if (t.isNotEmpty() && !isChatMuted) {
                                                        val m = TvRoomChatMessage(
                                                            id = System.currentTimeMillis().toString(),
                                                            sender = currentUserName,
                                                            text = t,
                                                            time = "الآن",
                                                            isMe = true,
                                                            avatarColor = Color(0xFF2563EB)
                                                        )
                                                        chatMessages.add(m)
                                                        syncSocket.broadcastChatMessage(t)
                                                        chatInputText = ""
                                                    }
                                                },
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .background(Color(0xFF2563EB), CircleShape)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Send,
                                                    contentDescription = "إرسال",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 3C. CAMERAS SUB-VIEW
                        // ----------------------------------------------------
                        TvRoomSubTab.CAMERAS -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Camera Controls Toolbar
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(0.5.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(
                                                onClick = { toggleCameraWithPermission() },
                                                shape = RoundedCornerShape(8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (isCameraActive) Color(0xFFDC2626) else Color(0xFF2563EB)
                                                ),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isCameraActive) Icons.Default.VideocamOff else Icons.Default.Videocam,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (isCameraActive) "إيقاف كاميرتي" else "تشغيل كاميرتي",
                                                    fontSize = 11.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }

                                            if (isCameraActive) {
                                                IconButton(
                                                    onClick = {
                                                        isFrontCamera = !isFrontCamera
                                                        ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                        syncSocket.broadcastCameraState(true, isFrontCamera)
                                                    },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.FlipCameraAndroid,
                                                        contentDescription = "تبديل الكاميرا",
                                                        tint = Color(0xFF2563EB)
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = "${roomUsers.count { it.hasCameraActive }} كاميرات نشطة",
                                            fontSize = 10.sp,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                }

                                // Cameras Grid
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    // 1. My Camera Box (hidden in stealth mode)
                                    if (!isStealthMode) {
                                        item {
                                            val localAvatarModel = remember(currentUserId, currentUserName) {
                                                val rawAvatar = com.almahala.netplay.UserManager.getCurrentUser(context)?.avatar.orEmpty()
                                                CloudflareClient.resolveAvatarModel(context, rawAvatar, currentUserId, currentUserName)
                                            }
                                            val hasLocalPhoto = localAvatarModel.toString().isNotBlank()
                                            Box(
                                                modifier = Modifier
                                                    .size(cameraBoxSize.sizeDp)
                                                    .clip(activeBoxShape)
                                                    .background(if (isDark) Color(0xFF0F172A) else Color(0xFFF8FAFC))
                                                    .border(2.dp, if (isCameraActive) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFCBD5E1)), activeBoxShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                            if (isCameraActive) {
                                                AndroidView(
                                                    factory = { ctx ->
                                                        TextureView(ctx).also { tv ->
                                                            ZegoCallManager.attachWatchPartyLocalView(tv)
                                                        }
                                                    },
                                                    update = { tv ->
                                                        ZegoCallManager.attachWatchPartyLocalView(tv)
                                                    },
                                                    onRelease = {
                                                        ZegoCallManager.attachWatchPartyLocalView(null)
                                                    },
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color(0xCC000000),
                                                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp)
                                                ) {
                                                    Text(
                                                        text = "أنت (مباشر)",
                                                        fontSize = 8.sp,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(Color(0xFF2563EB).copy(alpha = 0.14f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(32.dp)
                                                            .background(Color(0xFF2563EB).copy(alpha = 0.25f), CircleShape),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = currentUserName.take(1).ifBlank { "أ" },
                                                            color = Color(0xFF2563EB),
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 12.sp
                                                        )
                                                    }
                                                    if (hasLocalPhoto) {
                                                        AsyncImage(
                                                            model = localAvatarModel,
                                                            contentDescription = currentUserName,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color(0xCC000000),
                                                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp)
                                                ) {
                                                    Text(
                                                        text = "أنت",
                                                        fontSize = 8.sp,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    }

                                    // 2. Participants Cameras
                                    items(roomUsers.filter { it.id != currentUserId }) { participant ->
                                        val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision
                                        val isCamOpen = participant.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(participant.id)
                                        val isVideoReady = ZegoCallManager.isWatchPartyVideoReady(participant.id)
                                        Box(
                                            modifier = Modifier
                                                .size(cameraBoxSize.sizeDp)
                                                .clip(activeBoxShape)
                                                .background(if (isCamOpen) Color(0xFF0F172A) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC)))
                                                .border(2.dp, if (participant.isSpeaking) Color(0xFF10B981) else if (isCamOpen) Color(0xFF93C5FD) else (if (isDark) DarkBorder else Color(0xFFE2E8F0)), activeBoxShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isCamOpen) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(Color(0xFF0F172A)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    key(participant.id) {
                                                        AndroidView(
                                                            factory = { ctx ->
                                                                TextureView(ctx).also { tv ->
                                                                    ZegoCallManager.attachWatchPartyRemoteView(participant.id, tv)
                                                                }
                                                            },
                                                            update = { tv ->
                                                                if (zegoStreamRev >= 0) {
                                                                    ZegoCallManager.attachWatchPartyRemoteView(participant.id, tv)
                                                                }
                                                            },
                                                            onRelease = {
                                                                ZegoCallManager.attachWatchPartyRemoteView(participant.id, null)
                                                            },
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    }
                                                    if (!isVideoReady) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(32.dp)
                                                                .background(participant.avatarBg, CircleShape),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(
                                                                text = participant.name.take(1),
                                                                color = Color.White,
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 12.sp
                                                            )
                                                        }
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .size(7.dp)
                                                            .align(Alignment.TopEnd)
                                                            .padding(2.dp)
                                                            .background(Color(0xFF10B981), CircleShape)
                                                    )
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = Color(0xCC000000),
                                                        modifier = Modifier
                                                            .align(Alignment.BottomCenter)
                                                            .padding(bottom = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = participant.name,
                                                            fontSize = 8.sp,
                                                            color = Color.White,
                                                            maxLines = 1,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            } else {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(32.dp)
                                                            .background(participant.avatarBg, CircleShape),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = participant.name.take(1),
                                                            color = Color.White,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 12.sp
                                                        )
                                                    }
                                                    Text(
                                                        text = participant.name,
                                                        fontSize = 8.sp,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 3D. INTERCOM / WALKIE-TALKIE SUB-VIEW (Zego Loudspeaker)
                        // ----------------------------------------------------
                        TvRoomSubTab.INTERCOM -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val myUser = roomUsers.find { it.id == currentUserId }
                                val isMutedByMod = myUser?.isMutedVoice == true

                                Box(
                                    modifier = Modifier
                                        .size(135.dp)
                                        .background(
                                            if (isMutedByMod) Color(0xFF64748B) else if (isIntercomTalking) Color(0xFF10B981) else Color(0xFF2563EB),
                                            CircleShape
                                        )
                                        .border(4.dp, Color.White, CircleShape)
                                        .shadow(10.dp, CircleShape)
                                        .clickable {
                                            toggleIntercomWithPermission()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isMutedByMod) Icons.Default.MicOff else if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone,
                                        contentDescription = "تحدث",
                                        tint = Color.White,
                                        modifier = Modifier.size(52.dp)
                                    )
                                }
                                Text(
                                    text = if (isMutedByMod) "المايك مكتوم من قبل المشرف 🔇" else if (isIntercomTalking) "الميكروفون مفتوح - البث مباشر لجميع الأعضاء 🎙️" else "اضغط للتحدث في الهوكي توكي الصوتي المباشر",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isIntercomTalking) Color(0xFF10B981) else Color(0xFF1D4ED8)
                                )
                                Text(
                                    text = "الصوت مباشر من مكبر الصوت لجميع المتواجدين (Zego Audio Engine)",
                                    fontSize = 10.sp,
                                    color = Color(0xFF64748B)
                                )

                                ZegoLiveDiagnosticsCard(
                                    context = context,
                                    roomId = zegoAudioRoomId,
                                    roomType = "tv",
                                    isDark = isDark
                                )
                            }
                        }

                        // ----------------------------------------------------
                        // 3E. USERS SUB-VIEW (Real Participants & Roles)
                        // ----------------------------------------------------
                        TvRoomSubTab.USERS -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(roomUsers, key = { it.id }) { user ->
                                    val isMe = user.id == currentUserId
                                    val isSelected = selectedUserForPermissions?.id == user.id
                                    val canManage = (isHost || isAppOwner) && !isMe

                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isDark) DarkSurface else Color.White,
                                        border = BorderStroke(0.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedUserForPermissions = if (isSelected) null else user
                                            }
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(34.dp)
                                                            .background(user.avatarBg, CircleShape),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = user.name.take(1),
                                                            color = Color.White,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 13.sp
                                                        )
                                                    }
                                                    Column {
                                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Text(
                                                                text = user.name,
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                            )
                                                            if (isMe) {
                                                                Text(
                                                                    text = "(أنت)",
                                                                    fontSize = 10.sp,
                                                                    color = Color(0xFF2563EB),
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                        Text(
                                                            text = user.role,
                                                            fontSize = 9.sp,
                                                            color = if (user.isHost) Color(0xFF2563EB) else (if (isDark) DarkTextSecondary else Color(0xFF64748B))
                                                        )
                                                    }
                                                }

                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (user.isSpeaking) {
                                                        Icon(
                                                            imageVector = Icons.Default.VolumeUp,
                                                            contentDescription = "يتحدث",
                                                            tint = Color(0xFF10B981),
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                        contentDescription = null,
                                                        tint = Color(0xFF94A3B8),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }

                                            // Direct permission chips if expanded
                                            AnimatedVisibility(visible = isSelected) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if (canManage) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            TvInlinePermissionChip(
                                                                label = if (user.role.contains("مشرف")) "إلغاء الإشراف" else "ترقية لمشرف 🛡️",
                                                                icon = Icons.Default.Shield,
                                                                color = Color(0xFF2563EB),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = {
                                                                    val newRole = if (user.role.contains("مشرف")) "مشاهد" else "مشرف 🛡️"
                                                                    val updated = user.copy(role = newRole)
                                                                    val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                    if (idx >= 0) roomUsers[idx] = updated
                                                                    syncSocket.broadcastMemberAction(user.id, if (newRole.contains("مشرف")) "SET_MODERATOR" else "DEMOTE")
                                                                    Toast.makeText(context, "تم تعديل رتبة ${user.name}", Toast.LENGTH_SHORT).show()
                                                                }
                                                            )
                                                            TvInlinePermissionChip(
                                                                label = if (user.canChangeVideo) "منع التبديل 🔒" else "سماح بالتبديل 📺",
                                                                icon = Icons.Default.LiveTv,
                                                                color = if (user.canChangeVideo) Color(0xFFDC2626) else Color(0xFF10B981),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = {
                                                                    val updated = user.copy(canChangeVideo = !user.canChangeVideo)
                                                                    val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                    if (idx >= 0) roomUsers[idx] = updated
                                                                    syncSocket.broadcastMemberAction(user.id, if (updated.canChangeVideo) "ALLOW_VIDEO" else "RESTRICT_VIDEO")
                                                                    Toast.makeText(context, "تم تعديل صلاحية التبديل لـ ${user.name}", Toast.LENGTH_SHORT).show()
                                                                }
                                                            )
                                                        }
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            TvInlinePermissionChip(
                                                                label = if (user.isMutedVoice) "تشغيل المايك 🎙️" else "كتم المايك 🔇",
                                                                icon = if (user.isMutedVoice) Icons.Default.Mic else Icons.Default.MicOff,
                                                                color = Color(0xFFD97706),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = {
                                                                    val updated = user.copy(isMutedVoice = !user.isMutedVoice)
                                                                    val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                    if (idx >= 0) roomUsers[idx] = updated
                                                                    syncSocket.broadcastMemberAction(user.id, if (updated.isMutedVoice) "MUTE_VOICE" else "UNMUTE_VOICE")
                                                                }
                                                            )
                                                            TvInlinePermissionChip(
                                                                label = "طرد العضو 🚪",
                                                                icon = Icons.Default.ExitToApp,
                                                                color = Color(0xFFEF4444),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = {
                                                                    roomUsers.removeAll { it.id == user.id }
                                                                    syncSocket.broadcastMemberAction(user.id, "KICK")
                                                                    selectedUserForPermissions = null
                                                                    Toast.makeText(context, "تم طرد ${user.name} من الغرفة", Toast.LENGTH_SHORT).show()
                                                                }
                                                            )
                                                        }
                                                    } else if (isMe) {
                                                        TvInlinePermissionChip(
                                                            label = "مغادرة الغرفة 🚪",
                                                            icon = Icons.Default.Logout,
                                                            color = Color(0xFFEF4444),
                                                            modifier = Modifier.fillMaxWidth(),
                                                            onClick = { isExitConfirmDialogOpen = true }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 3F. SETTINGS SUB-VIEW
                        // ----------------------------------------------------
                        TvRoomSubTab.SETTINGS -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // 1. Room Name & Identity Card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(
                                                    imageVector = Icons.Default.LiveTv,
                                                    contentDescription = null,
                                                    tint = Color(0xFF2563EB),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = roomTitle,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isHost) (if (isDark) Color(0xFF1E3A8A) else Color(0xFFEFF6FF)) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9))
                                            ) {
                                                Text(
                                                    text = if (isHost) "مضيف الغرفة 👑" else "مشاهد متصل 👤",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isHost) Color(0xFF2563EB) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "معرّف الغرفة: $roomId • كود الانضمام: $roomCode",
                                            fontSize = 10.sp,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                }

                                // 2. Walkie-Talkie Audio Settings Card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(
                                                imageVector = Icons.Default.RecordVoiceOver,
                                                contentDescription = null,
                                                tint = Color(0xFF10B981),
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                text = "إعدادات صوت الهوكي توكي 🎙️",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }

                                        TvSettingsSwitchRow(
                                            title = "إلغاء الضوضاء الذكي (AI Noise Suppression)",
                                            subtitle = "تصفية صوت التشويش المحيط بالميكروفون",
                                            checked = isNoiseSuppressionEnabled,
                                            isDark = isDark,
                                            onCheckedChange = { checked ->
                                                isNoiseSuppressionEnabled = checked
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        )

                                        TvSettingsSwitchRow(
                                            title = "مانع الصدى الصوتي (Echo Cancellation)",
                                            subtitle = "منع ارتداد صوت القناة داخل الميكروفون",
                                            checked = isEchoCancellationEnabled,
                                            isDark = isDark,
                                            onCheckedChange = { checked ->
                                                isEchoCancellationEnabled = checked
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        )

                                        TvSettingsSwitchRow(
                                            title = "إخراج الصوت عبر مكبر الصوت الخارجي",
                                            subtitle = "صوت الهوكي توكي يخرج من مكبر الصوت الرئيسي",
                                            checked = isIntercomLoudspeaker,
                                            isDark = isDark,
                                            onCheckedChange = { checked ->
                                                isIntercomLoudspeaker = checked
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                ZegoCallManager.setSpeakerEnabled(context, checked)
                                            }
                                        )
                                    }
                                }

                                // 3. Exit / Admin Delete Room Buttons
                                Button(
                                    onClick = { isExitConfirmDialogOpen = true },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFDC2626),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Logout,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isHost && !isStealthMode) "إنهاء الغرفة وإغلاقها للجميع 🚪" else "مغادرة الغرفة",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                if (isAppOwner && !(isHost && !isStealthMode)) {
                                    Button(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            TvChannelsRoomManager.deleteRoom(context, roomId) { _, msg ->
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                syncSocket.disconnect()
                                                ZegoCallManager.stopWatchPartyCamera()
                                                ZegoCallManager.stopPublishingAudio()
                                                ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                                                RealVoipEngine.stopVoipSession(context.applicationContext)
                                                onBack()
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF991B1B),
                                            contentColor = Color.White
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteForever,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "حذف وإنهاء الغرفة نهائياً (للمدير) 🗑️",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ====================================================
            // EXIT ROOM CONFIRMATION DIALOG (100% Matching Movies Room)
            // ====================================================
            if (isExitConfirmDialogOpen) {
                Dialog(
                    onDismissRequest = { isExitConfirmDialogOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = com.almahala.netplay.AppSettingsManager.composeRoomSecurePolicy()
                    )
                ) {
                    com.almahala.netplay.AppSettingsManager.EnforceSecureRoomDialogWindow()
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .clip(RoundedCornerShape(22.dp)),
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        shadowElevation = 10.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .background(Color(0xFFFEF2F2), CircleShape)
                                    .border(1.dp, Color(0xFFFECACA), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Logout,
                                    contentDescription = null,
                                    tint = Color(0xFFDC2626),
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Text(
                                text = if (isHost) "هل تريد الخروج وإنهاء الغرفة؟" else "هل تود الخروج من الغرفة؟",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = if (isHost)
                                    "سيتم إغلاق الغرفة للجميع وإنهاء البث المتزامن."
                                else
                                    "يمكنك العودة للانضمام إلى الغرفة لاحقاً.",
                                fontSize = 11.sp,
                                color = Color(0xFF64748B),
                                textAlign = TextAlign.Center
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { isExitConfirmDialogOpen = false },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFF1F5F9),
                                        contentColor = Color(0xFF334155)
                                    ),
                                    border = BorderStroke(1.dp, Color(0xFFCBD5E1))
                                ) {
                                    Text(
                                        text = "لا",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Button(
                                    onClick = {
                                        isExitConfirmDialogOpen = false
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (isHost && !isStealthMode) {
                                            TvChannelsRoomManager.deleteRoom(context, roomId) { _, _ -> }
                                        }
                                        syncSocket.disconnect()
                                        ZegoCallManager.stopWatchPartyCamera()
                                        ZegoCallManager.stopPublishingAudio()
                                        ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                                        RealVoipEngine.stopVoipSession(context.applicationContext)
                                        onBack()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFDC2626),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text(
                                        text = if (isHost && !isStealthMode) "إنهاء وإغلاق" else "نعم",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (isAppOwner && !(isHost && !isStealthMode)) {
                                Button(
                                    onClick = {
                                        isExitConfirmDialogOpen = false
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        TvChannelsRoomManager.deleteRoom(context, roomId) { _, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            syncSocket.disconnect()
                                            ZegoCallManager.stopWatchPartyCamera()
                                            ZegoCallManager.stopPublishingAudio()
                                            ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                                            RealVoipEngine.stopVoipSession(context.applicationContext)
                                            onBack()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF991B1B),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text(
                                        text = "حذف الغرفة نهائياً للجميع 🗑️",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------
// DEDICATED HELPER COMPOSABLES FOR TV ROOM
// ----------------------------------------------------
@Composable
private fun TvDockIconButton(
    icon: ImageVector,
    label: String = "",
    isActive: Boolean,
    badgeCount: Int? = null,
    showLiveDot: Boolean = false,
    isDark: Boolean = false,
    onClick: () -> Unit
) {
    val activeBg by animateColorAsState(
        targetValue = if (isActive) {
            if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.55f) else Color(0xFFEFF6FF)
        } else Color.Transparent,
        animationSpec = tween(180),
        label = "dock_bg"
    )
    val tintColor by animateColorAsState(
        targetValue = if (isActive) {
            if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
        } else {
            if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
        },
        animationSpec = tween(180),
        label = "dock_tint"
    )
    val dockSurfaceBg = if (isDark) DarkSurface else Color.White

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(activeBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 3.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier.size(width = 34.dp, height = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tintColor,
                    modifier = Modifier.size(if (isActive) 20.dp else 18.dp)
                )
                if (badgeCount != null && badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .defaultMinSize(minWidth = 15.dp)
                            .height(15.dp)
                            .background(Color(0xFF2563EB), CircleShape)
                            .border(1.5.dp, dockSurfaceBg, CircleShape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (badgeCount > 99) "99+" else "$badgeCount",
                            fontSize = 8.5.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color.White,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                } else if (showLiveDot) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .align(Alignment.TopEnd)
                            .offset(x = (-1).dp, y = 1.dp)
                            .background(Color(0xFF10B981), CircleShape)
                            .border(1.5.dp, dockSurfaceBg, CircleShape)
                    )
                }
            }
            if (label.isNotEmpty()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = label,
                    fontSize = 9.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    fontFamily = TajawalFontFamily,
                    color = tintColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TvInlinePermissionChip(
    label: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.3f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = color
            )
        }
    }
}

@Composable
private fun TvSettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    isDark: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
            )
            Text(
                text = subtitle,
                fontSize = 9.sp,
                color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF2563EB),
                uncheckedThumbColor = Color(0xFFCBD5E1),
                uncheckedTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
            )
        )
    }
}

@Composable
private fun TvRoomVoiceBubble(
    audioUrl: String,
    durationSec: Int,
    isMe: Boolean,
    timeStr: String,
    isDark: Boolean
) {
    val context = LocalContext.current
    var isPlayingVoice by remember(audioUrl) { mutableStateOf(false) }
    var progress by remember(audioUrl) { mutableFloatStateOf(0f) }
    var elapsedSec by remember(audioUrl) { mutableIntStateOf(0) }
    var totalSec by remember(audioUrl) { mutableIntStateOf(durationSec.coerceAtLeast(1)) }
    val playerRef = remember(audioUrl) { java.util.concurrent.atomic.AtomicReference<MediaPlayer?>(null) }

    DisposableEffect(audioUrl) {
        onDispose {
            try { playerRef.get()?.stop() } catch (_: Exception) {}
            try { playerRef.get()?.release() } catch (_: Exception) {}
            playerRef.set(null)
        }
    }

    LaunchedEffect(isPlayingVoice) {
        while (isPlayingVoice) {
            delay(200)
            val mp = playerRef.get()
            if (mp != null && mp.isPlaying) {
                val dur = mp.duration
                val pos = mp.currentPosition
                if (dur > 0) {
                    progress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    elapsedSec = (pos / 1000).coerceAtLeast(0)
                    totalSec = (dur / 1000).coerceAtLeast(1)
                }
            }
        }
    }

    fun togglePlay() {
        val current = playerRef.get()
        if (current != null) {
            try {
                if (current.isPlaying) {
                    current.pause()
                    isPlayingVoice = false
                } else {
                    current.start()
                    isPlayingVoice = true
                }
                return
            } catch (_: Exception) {
                try { current.release() } catch (_: Exception) {}
                playerRef.set(null)
            }
        }
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(context.applicationContext, Uri.parse(audioUrl))
                setOnPreparedListener {
                    totalSec = (it.duration / 1000).coerceAtLeast(1)
                    it.start()
                    isPlayingVoice = true
                }
                setOnCompletionListener {
                    isPlayingVoice = false
                    progress = 0f
                    elapsedSec = 0
                }
                setOnErrorListener { _, _, _ ->
                    isPlayingVoice = false
                    true
                }
                prepareAsync()
            }
            playerRef.set(mp)
        } catch (_: Exception) {
            isPlayingVoice = false
            Toast.makeText(context, "تعذر تشغيل البصمة الصوتية", Toast.LENGTH_SHORT).show()
        }
    }

    val fgColor = if (isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
    val subColor = if (isMe) Color(0xFFDBEAFE) else (if (isDark) DarkTextSecondary else Color(0xFF64748B))
    val accentBg = if (isMe) Color.White.copy(alpha = 0.22f) else Color(0xFF2563EB).copy(alpha = 0.14f)
    val accentTint = if (isMe) Color.White else Color(0xFF2563EB)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier
            .widthIn(min = 160.dp, max = 220.dp)
            .padding(vertical = 2.dp)
    ) {
        Surface(
            onClick = { togglePlay() },
            shape = CircleShape,
            color = accentBg,
            modifier = Modifier.size(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isPlayingVoice) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlayingVoice) "إيقاف" else "تشغيل",
                    tint = accentTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = accentTint,
                trackColor = if (isMe) Color.White.copy(alpha = 0.25f) else Color(0xFFCBD5E1)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val showSec = if (isPlayingVoice || elapsedSec > 0) elapsedSec else totalSec
                Text(
                    text = String.format(java.util.Locale.US, "%02d:%02d", showSec / 60, showSec % 60),
                    fontSize = 9.sp,
                    color = fgColor,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = timeStr,
                    fontSize = 8.sp,
                    color = subColor,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

