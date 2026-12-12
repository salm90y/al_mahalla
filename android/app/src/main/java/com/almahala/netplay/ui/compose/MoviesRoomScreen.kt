package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.TextureView
import java.io.File
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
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
import coil.compose.AsyncImage
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ----------------------------------------------------
// 1. DATA MODELS & ENUMS FOR MOVIES & SERIES ROOM
// ----------------------------------------------------
enum class MoviesRoomSubTab {
    PLAYER,
    CHAT,
    CAMERAS,
    INTERCOM,
    USERS,
    SETTINGS
}

data class MoviesChatMessage(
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

data class MoviesRoomUser(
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

private fun formatTime(seconds: Float): String {
    val totalSec = seconds.toInt().coerceAtLeast(0)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) {
        String.format("%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%02d:%02d", mins, secs)
    }
}

// ----------------------------------------------------
// 2. MAIN COMPOSABLE: MoviesRoomScreen
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoviesRoomScreen(
    roomId: String = "",
    initialStreamUrl: String = "",
    roomTitle: String = "سينما الأفلام والمسلسلات",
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
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context).ifBlank { "أحمد" } }
    val isAppOwner = remember { MoviesRoomManager.isAppOwner(context) }
    val isHost = remember(roomId, currentUserId, currentUserName, isStealthMode) {
        if (isStealthMode) {
            false
        } else {
            isAppOwner ||
                roomTitle.contains(currentUserName) ||
                MoviesRoomManager.activeRealRooms.find { it.roomId == roomId }?.let {
                    it.hostId == currentUserId || it.hostName == currentUserName
                } == true
        }
    }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }
    val myRoomScreenshotPref = com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlockState.value

    // Sub-tab selection (PLAYER default)
    var activeSubTab by remember { mutableStateOf<MoviesRoomSubTab>(MoviesRoomSubTab.PLAYER) }
    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }

    // Movies Catalog state populated from authentic M3U playlist
    val moviesCatalog = remember { mutableStateListOf<MovieItem>() }

    // Active currently playing movie
    var currentMovie by remember(initialStreamUrl) {
        val found = moviesCatalog.find { it.streamUrl == initialStreamUrl }
        mutableStateOf(
            found ?: MovieItem(
                id = "m3u_active",
                title = roomTitle.ifBlank { "فلم سينمائي متزامن" },
                name = roomTitle.ifBlank { "فلم سينمائي متزامن" },
                poster = "",
                streamUrl = initialStreamUrl,
                category = "محتوى الأدمن",
                duration = "مباشر",
                year = "2024"
            )
        )
    }

    // Playback and Synchronization States
    var isPlaying by remember { mutableStateOf(true) }
    var videoVolume by remember { mutableFloatStateOf(1.0f) }
    var currentPositionSec by remember { mutableFloatStateOf(0f) }
    var totalDurationSec by remember { mutableFloatStateOf(7200f) }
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
    var selectedMediaType by remember { mutableStateOf("الكل") }
    var isSearchModalOpen by remember { mutableStateOf(false) }
    var isSearchingMovies by remember { mutableStateOf(false) }
    val searchResults = remember { mutableStateListOf<MovieItem>() }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var isRoomDisposed by remember { mutableStateOf(false) }

    // Walkie-Talkie Intercom State (Real Zego Engine + Loudspeaker)
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }

    // Cameras Configuration & State: Small by default as requested
    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf<CameraBoxSize>(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf<CameraBoxShape>(CameraBoxShape.ROUNDED) }

    // Dialog & Permission States
    var selectedUserForPermissions by remember { mutableStateOf<MoviesRoomUser?>(null) }

    // Room Participants state (Real authentic users only)
    val roomUsers = remember {
        mutableStateListOf<MoviesRoomUser>().apply {
            if (!isStealthMode) {
                add(
                    MoviesRoomUser(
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

    LaunchedEffect(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled) {
        ZegoCallManager.setAudioProcessingOptions(
            ans = isNoiseSuppressionEnabled,
            aec = isEchoCancellationEnabled,
            agc = isAutoGainControlEnabled
        )
    }

    // Live Room Chat Messages State
    val chatMessages = remember {
        mutableStateListOf(
            MoviesChatMessage("1", "النظام", "مرحباً بك في غرفة $roomTitle! المشاهدة والدردشة متزامنة بالكامل ⚡", "الآن", false, Color(0xFF2563EB))
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(chatMessages.size) {
        if (chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(chatMessages.size - 1)
        }
    }

    // Load authentic M3U playlist on launch
    LaunchedEffect(Unit) {
        coroutineScope.launch {
            try {
                val authentic = MoviesSearchEngine.searchMovies(context, "")
                if (authentic.isNotEmpty()) {
                    moviesCatalog.clear()
                    moviesCatalog.addAll(authentic)
                }
            } catch (_: Exception) {}
        }
        CloudflareClient.fetchAdminM3uPlaylists(context) { playlists ->
                playlists.filter { it.id.startsWith("movies_", ignoreCase = true) }.forEach { playlist ->
                    fun addImported(raw: String) {
                        val parsed = parseM3uContent(raw)
                        val mapped = parsed.map { item ->
                            MovieItem(
                                id = "admin_${playlist.id}_${item.id}",
                                title = item.name,
                                name = item.name,
                                poster = item.logoUrl,
                                streamUrl = item.streamUrl,
                                category = item.groupTitle.ifBlank { "أفلام الإدارة" },
                                duration = "مباشر",
                                year = "",
                                isSeries = item.groupTitle.contains("مسلسل", ignoreCase = true) ||
                                    item.groupTitle.contains("series", ignoreCase = true) ||
                                    item.name.contains("حلقة", ignoreCase = true)
                            )
                        }
                        if (mapped.isNotEmpty()) {
                            moviesCatalog.removeAll { it.id == "admin_movies_${playlist.id}" || it.id.startsWith("admin_${playlist.id}_") }
                            moviesCatalog.addAll(0, mapped)
                        }
                    }
                    when {
                        playlist.content.isNotBlank() -> addImported(playlist.content)
                        playlist.url.isNotBlank() && playlist.url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".ts") || it.endsWith(".mp4") } -> {
                            moviesCatalog.add(0, MovieItem(
                                id = "admin_movies_${playlist.id}", title = playlist.name, name = playlist.name,
                                poster = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
                                streamUrl = playlist.url, category = "أفلام الإدارة", duration = "مباشر", year = ""
                            ))
                        }
                        playlist.url.isNotBlank() -> CloudflareClient.fetchAdminM3uRemoteContent(context, playlist.url) { ok, raw ->
                            if (ok && raw.isNotBlank() && !raw.startsWith("__DIRECT_STREAM__:")) addImported(raw)
                            else if (ok && raw.startsWith("__DIRECT_STREAM__:")) {
                                moviesCatalog.add(0, MovieItem(
                                    id = "admin_movies_${playlist.id}", title = playlist.name, name = playlist.name,
                                    poster = "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80",
                                    streamUrl = raw.removePrefix("__DIRECT_STREAM__:"), category = "أفلام الإدارة", duration = "مباشر", year = ""
                                ))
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
                currentMovie = MovieItem(
                    id = "synced_${System.currentTimeMillis()}",
                    title = title.ifBlank { "فلم متزامن" },
                    name = title.ifBlank { "فلم متزامن" },
                    poster = poster.ifBlank { "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80" },
                    streamUrl = stream,
                    category = "سينما متزامنة",
                    duration = "مباشر"
                )
                isPlaying = true
                currentPositionSec = 0f
                webViewRef?.evaluateJavascript(
                    "if (typeof loadStream === 'function') { loadStream('$stream'); }",
                    null
                )
                Toast.makeText(context, "تم تغيير الفلم للغرفة: ${title.take(30)} 🎬", Toast.LENGTH_SHORT).show()
            },
            onPlaybackStateReceived = { playState, pos ->
                if (pos >= 0f && kotlin.math.abs(currentPositionSec - pos) > 2.0f) {
                    currentPositionSec = pos
                    webViewRef?.evaluateJavascript("if (typeof seekTo === 'function') { seekTo($pos); }", null)
                }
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
                    chatMessages.add(newMsg.copy(text = "📷 صورة", imageUrl = imgUri))
                } else if (newMsg.text.startsWith("[AUDIO]:")) {
                    val rawAudio = newMsg.text.removePrefix("[AUDIO]:")
                    val parts = rawAudio.split("|")
                    val aUrl = parts.getOrNull(0).orEmpty()
                    val aDur = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    chatMessages.add(
                        newMsg.copy(
                            text = "🎤 رسالة صوتية",
                            audioUrl = aUrl,
                            audioDurationSec = aDur
                        )
                    )
                } else {
                    chatMessages.add(newMsg)
                }
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                    client.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                    client.broadcastRoomPrivacyState(com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastMovieChange(currentMovie.streamUrl, currentMovie.title, currentMovie.poster)
                        client.broadcastPlaybackState(isPlaying, currentPositionSec)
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
                            Toast.makeText(context, "منحك المشرف صلاحية التحكم في الفيديو 🎬", Toast.LENGTH_SHORT).show()
                        }
                        "RESTRICT_VIDEO" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            Toast.makeText(context, "تم تقييد صلاحية التحكم في الفيديو 🔒", Toast.LENGTH_SHORT).show()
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
                        roomUsers.add(MoviesRoomUser(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد", isSpeaking = isTalking))
                    }
                }
            },
            onCameraStateReceived = { uId, uName, isCamActive, isFront ->
                if (uId.isNotEmpty() && !uId.equals(currentUserId, true) && !uId.startsWith("stealth_")) {
                    val idx = roomUsers.indexOfFirst { it.id == uId }
                    if (idx >= 0) {
                        roomUsers[idx] = roomUsers[idx].copy(hasCameraActive = isCamActive, isFrontCamera = isFront)
                    } else {
                        roomUsers.add(MoviesRoomUser(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد", hasCameraActive = isCamActive, isFrontCamera = isFront))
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
                        roomUsers.add(MoviesRoomUser(id = uId, name = uName.ifBlank { "مشاهد" }, role = "مشاهد"))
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
                            MoviesRoomUser(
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
        Log.d("MoviesRoomScreen", "[ANDROID-PERM] cameraPermissionLauncher result: granted=$isGranted")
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
            Log.e("MoviesRoomScreen", "[ANDROID-PERM] CAMERA permission denied in MoviesRoomScreen")
            Toast.makeText(context, "يرجى منح إذن الكاميرا للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Log.d("MoviesRoomScreen", "[ANDROID-PERM] audioPermissionLauncher result: granted=$isGranted")
        if (isStealthMode) {
            isIntercomTalking = false
            return@rememberLauncherForActivityResult
        }
        if (isGranted) {
            isIntercomTalking = true
            ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
            ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
            ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            syncSocket.broadcastVoiceState(true)
            Toast.makeText(context, "تم تفعيل الميكروفون 🎙️", Toast.LENGTH_SHORT).show()
        } else {
            Log.e("MoviesRoomScreen", "[ANDROID-PERM] RECORD_AUDIO permission denied in MoviesRoomScreen")
            Toast.makeText(context, "يرجى منح إذن الميكروفون للمتابعة 🔒", Toast.LENGTH_SHORT).show()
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
                    val fileName = "mov_voice_${System.currentTimeMillis()}.m4a"
                    CloudflareClient.uploadMediaFile(context, bytes, fileName, "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(
                                    MoviesChatMessage(
                                        id = "movm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
                                        sender = currentUserName,
                                        text = "🎤 رسالة صوتية",
                                        time = "الآن",
                                        isMe = true,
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
            val outFile = File(dir, "mov_voice_${System.currentTimeMillis()}.m4a")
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

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (isStealthMode) return@rememberLauncherForActivityResult
        if (uri != null) {
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        CloudflareClient.uploadMediaFile(context, bytes, "mov_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                            coroutineScope.launch(Dispatchers.Main) {
                                if (ok && !r2Url.isNullOrBlank()) {
                                    val msg = MoviesChatMessage(
                                        id = System.currentTimeMillis().toString(),
                                        sender = currentUserName,
                                        text = "📷 صورة",
                                        time = "الآن",
                                        isMe = true,
                                        imageUrl = r2Url
                                    )
                                    chatMessages.add(msg)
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

    fun toggleCameraWithPermission() {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "movies",
                eventTag = if (isCameraActive) "CAM_OFF_TAP_MOVIES" else "CAM_ON_TAP_MOVIES",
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
                roomType = "movies",
                eventTag = if (isIntercomTalking) "MIC_OFF_TAP_MOVIES" else "MIC_ON_TAP_MOVIES",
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
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
                syncSocket.broadcastVoiceState(true)
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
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
                roomType = "movies"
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
                roomType = "movies",
                eventTag = "ROOM_ENTER_MOVIES",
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
                roomType = "movies"
            )
        } catch (_: Throwable) {}
    }

    // Connect WebSocket and fetch authoritative initial state
    LaunchedEffect(roomId) {
        try {
            syncSocket.connect()
            MoviesRoomManager.getRoomLatest(context, roomId) { latestRoom: PublicMoviesRoom? ->
                if (latestRoom != null && latestRoom.streamUrl.isNotBlank()) {
                    currentMovie = MovieItem(
                        id = "synced_${System.currentTimeMillis()}",
                        title = latestRoom.currentMovieTitle.ifBlank { "فلم سينمائي متزامن" },
                        name = latestRoom.currentMovieTitle.ifBlank { "فلم سينمائي متزامن" },
                        poster = latestRoom.posterUrl.ifBlank { "https://images.unsplash.com/photo-1536440136628-849c177e76a1?w=600&auto=format&fit=crop&q=80" },
                        streamUrl = latestRoom.streamUrl,
                        category = "سينما متزامنة",
                        duration = "مباشر"
                    )
                }
            }
            if (!isStealthMode) {
                delay(350)
                val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                syncSocket.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                syncSocket.broadcastRoomPrivacyState(com.almahala.netplay.AppSettingsManager.isRoomScreenshotBlock(context))
            }
        } catch (_: Throwable) {}
    }

    // Periodic Heartbeat Sync: Host synchronizes playhead every 8 seconds
    LaunchedEffect(isPlaying, isHost, isStealthMode) {
        if (isHost && !isStealthMode && isPlaying) {
            while (true) {
                delay(8000)
                if (isPlaying) {
                    syncSocket.broadcastPlaybackState(true, currentPositionSec)
                }
            }
        }
    }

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
                webViewRef?.destroy()
                webViewRef = null
            } catch (_: Throwable) {}
        }
    }

    // Seeking & Playback Control Functions with TRUE ROOM SYNCHRONIZATION
    fun performSeek(targetSeconds: Float) {
        val myUser = roomUsers.find { it.id == currentUserId }
        val canControl = isHost || isAppOwner || (myUser?.canChangeVideo == true) || roomUsers.size <= 1
        if (!canControl) {
            Toast.makeText(context, "التحكم في تقديم وإيقاف الفيديو مخصص للمشرفين 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val safeTarget = targetSeconds.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
        currentPositionSec = safeTarget
        webViewRef?.evaluateJavascript("if (typeof seekTo === 'function') { seekTo($safeTarget); }", null)
        syncSocket.broadcastPlaybackState(isPlaying, safeTarget)
    }

    fun togglePlayback() {
        val myUser = roomUsers.find { it.id == currentUserId }
        val canControl = isHost || isAppOwner || (myUser?.canChangeVideo == true) || roomUsers.size <= 1
        if (!canControl) {
            Toast.makeText(context, "التحكم في تشغيل وإيقاف الفيديو مخصص للمشرفين 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val nextPlay = !isPlaying
        isPlaying = nextPlay
        if (nextPlay) {
            webViewRef?.evaluateJavascript("if (typeof playVideo === 'function') { playVideo(); }", null)
        } else {
            webViewRef?.evaluateJavascript("if (typeof pauseVideo === 'function') { pauseVideo(); }", null)
        }
        syncSocket.broadcastPlaybackState(nextPlay, currentPositionSec)
    }

    // Direct, Instant Movie Change that IMMEDIATELY updates on Room Owner & All Users
    fun playSelectedMovie(movie: MovieItem) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        currentMovie = movie
        isPlaying = true
        currentPositionSec = 0f
        isSearchModalOpen = false

        val stream = movie.streamUrl.trim()
        val jsCmd = """
            (function() {
                if (typeof loadStream === 'function') {
                    loadStream('$stream');
                }
            })();
        """.trimIndent()
        webViewRef?.evaluateJavascript(jsCmd, null)

        // Broadcast to room owner and all participants
        MoviesRoomManager.updateRoomMovie(context, roomId, stream, movie.title, movie.poster)
        syncSocket.broadcastMovieChange(stream, movie.title, movie.poster)
        syncSocket.broadcastPlaybackState(true, 0f)
        Toast.makeText(context, "جاري تشغيل: ${movie.title.take(35)}... 🎬", Toast.LENGTH_SHORT).show()
    }

    fun executeSearch(query: String) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val cleanQuery = query.trim()
        searchQuery = cleanQuery
        searchResults.clear()
        val matches = moviesCatalog.filter { item ->
            cleanQuery.isBlank() ||
                item.title.contains(cleanQuery, ignoreCase = true) ||
                item.name.contains(cleanQuery, ignoreCase = true) ||
                item.category.contains(cleanQuery, ignoreCase = true) ||
                item.year.contains(cleanQuery)
        }
        searchResults.addAll(matches)
        isSearchingMovies = false
        isSearchModalOpen = true
    }

    // Camera box shape converter
    val activeBoxShape = when (cameraBoxShape) {
        CameraBoxShape.ROUNDED -> RoundedCornerShape(12.dp)
        CameraBoxShape.SQUARE -> RoundedCornerShape(2.dp)
        CameraBoxShape.CIRCLE -> CircleShape
    }

    // Full RTL Root Layout matching YouTubeRoomScreen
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
                // 1. DEDICATED TOP VIDEO PLAYER BOX (Pure Video Stream, Framed & Clean)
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
                                    userAgentString = "IPTVSmartersPro/1.0.0 (Linux; Android 14) AppleWebKit/537.36"
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        if (request == null) return
                                        val res = request.resources ?: emptyArray()
                                        val needsAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                        val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                                        val hasAudio = !needsAudio || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                        val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                        Log.d("MoviesRoomScreen", "[ANDROID-PERM] WebChromeClient.onPermissionRequest res=${res.joinToString()} granted=${hasAudio && hasVideo}")
                                        if (hasAudio && hasVideo) request.grant(res) else request.deny()
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                                }
                                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                                addJavascriptInterface(
                                    object {
                                        @JavascriptInterface
                                        fun reportTime(curr: Float, dur: Float) {
                                            mainHandler.post {
                                                currentPositionSec = curr
                                                if (dur > 0f) totalDurationSec = dur
                                            }
                                        }

                                        @JavascriptInterface
                                        fun reportState(state: Int) {
                                            mainHandler.post {
                                                if (state == 1) isPlaying = true
                                                else if (state == 2) isPlaying = false
                                            }
                                        }
                                    },
                                    "AndroidBridge"
                                )
                                webViewRef = this

                                val initialUrl = currentMovie.streamUrl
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
                                                width: 100%; height: 100%;
                                                background: #000000;
                                                overflow: hidden;
                                                display: flex; align-items: center; justify-content: center;
                                                user-select: none; -webkit-user-select: none;
                                            }
                                            #player-container {
                                                width: 100%; height: 100%;
                                                position: relative;
                                                overflow: hidden;
                                                background: #000000;
                                            }
                                            video {
                                                width: 100% !important;
                                                height: 100% !important;
                                                object-fit: cover !important;
                                                background: #000000;
                                                transform: scale(1.02);
                                                transform-origin: center center;
                                            }
                                            #touch-shield {
                                                position: absolute;
                                                top: 0; left: 0;
                                                width: 100%; height: 100%;
                                                z-index: 9999;
                                                background: transparent;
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
                                                        hls = new Hls();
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

                                            function seekTo(sec) {
                                                try {
                                                    if (video && isFinite(sec)) video.currentTime = sec;
                                                } catch(e) {}
                                            }

                                            function setPlayerVolume(vol) {
                                                try {
                                                    if (video) {
                                                        video.volume = vol / 100.0;
                                                        video.muted = (vol <= 0);
                                                    }
                                                } catch(e) {}
                                            }

                                            video.addEventListener('timeupdate', function() {
                                                try {
                                                    if (window.AndroidBridge && window.AndroidBridge.reportTime) {
                                                        window.AndroidBridge.reportTime(video.currentTime || 0, video.duration || 0);
                                                    }
                                                } catch(e) {}
                                            });

                                            video.addEventListener('play', function() {
                                                try {
                                                    if (window.AndroidBridge && window.AndroidBridge.reportState) {
                                                        window.AndroidBridge.reportState(1);
                                                    }
                                                } catch(e) {}
                                            });

                                            video.addEventListener('pause', function() {
                                                try {
                                                    if (window.AndroidBridge && window.AndroidBridge.reportState) {
                                                        window.AndroidBridge.reportState(2);
                                                    }
                                                } catch(e) {}
                                            });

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
                    if (currentMovie.streamUrl.isBlank()) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color(0xB3000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(38.dp))
                                Text("بانتظار اختيار فيلم أو مسلسل", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                Text("اختر محتوى من مربعات المكتبة أدناه", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = Color(0xFFCBD5E1))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // ====================================================
                // 3. SUB-TABS DOCK BAR (Slim, identical to YouTube Room)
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
                        // 1. Catalog / Player
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.PlayCircle,
                                label = "الأفلام",
                                isActive = activeSubTab == MoviesRoomSubTab.PLAYER,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.PLAYER }
                            )
                        }
                        // 2. Chat
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.ChatBubbleOutline,
                                label = "الدردشة",
                                isActive = activeSubTab == MoviesRoomSubTab.CHAT,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.CHAT }
                            )
                        }
                        // 3. CAMERAS (Side-by-side free layout)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.Videocam,
                                label = "الكاميرات",
                                isActive = activeSubTab == MoviesRoomSubTab.CAMERAS,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.CAMERAS }
                            )
                        }
                        // 4. Intercom / Walkie-Talkie
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.RecordVoiceOver,
                                label = "النداء",
                                isActive = activeSubTab == MoviesRoomSubTab.INTERCOM,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.INTERCOM }
                            )
                        }
                        // 5. Participants / Permissions (Shows user count clearly in red)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.PeopleOutline,
                                label = "الأعضاء",
                                isActive = activeSubTab == MoviesRoomSubTab.USERS,
                                badgeCount = roomUsers.size,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.USERS }
                            )
                        }
                        // 6. Settings (Volume + Seek Controls + Play/Pause)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            MoviesDockIconButton(
                                icon = Icons.Default.Settings,
                                label = "الإعدادات",
                                isActive = activeSubTab == MoviesRoomSubTab.SETTINGS,
                                isDark = isDark,
                                onClick = { activeSubTab = MoviesRoomSubTab.SETTINGS }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // ====================================================
                // 4. SUB-TAB CONTENT CONTAINER
                // ====================================================
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (activeSubTab) {
                        // ----------------------------------------------------
                        // 4A. PLAYER SUB-VIEW (قائمة الأفلام والمسلسلات مع حقل وزر البحث المدمج بالأعلى)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.PLAYER -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Modern, Elegant Search Bar at the Top of Suggestions Container
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    shadowElevation = 0.5.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = null,
                                            tint = Color(0xFF2563EB),
                                            modifier = Modifier.size(18.dp)
                                        )

                                        BasicTextField(
                                            value = searchQuery,
                                            onValueChange = { searchQuery = it },
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                fontSize = 12.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                fontWeight = FontWeight.Medium
                                            ),
                                            cursorBrush = SolidColor(Color(0xFF2563EB)),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(onSearch = { executeSearch(searchQuery) }),
                                            modifier = Modifier.weight(1f),
                                            decorationBox = { innerTextField ->
                                                if (searchQuery.isEmpty()) {
                                                    Text(
                                                        text = "ابحث عن أي فيلم أو مسلسل...",
                                                        fontSize = 12.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextSecondary else Color(0xFF94A3B8)
                                                    )
                                                }
                                                innerTextField()
                                            }
                                        )

                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(
                                                onClick = { searchQuery = "" },
                                                modifier = Modifier.size(22.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "مسح",
                                                    tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }

                                        // Modern Search Action Button
                                        Surface(
                                            onClick = { executeSearch(searchQuery) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF2563EB)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Search,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = "بحث",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                }

                                // Search Loading Indicator
                                if (isSearchingMovies) {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .clip(RoundedCornerShape(2.dp)),
                                        color = Color(0xFF2563EB),
                                        trackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                    )
                                }

                                // Movie/series filters use the type parsed from admin M3U group metadata.
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(listOf("الكل", "الأفلام", "المسلسلات")) { kind ->
                                        val selected = selectedMediaType == kind
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = if (selected) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color(0xFFF1F5F9)),
                                            border = BorderStroke(1.dp, if (selected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))),
                                            modifier = Modifier.clickable { selectedMediaType = kind }
                                        ) {
                                            Text(
                                                text = kind,
                                                fontSize = 11.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                fontFamily = TajawalFontFamily,
                                                color = if (selected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF475569)),
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }

                                // Admin-managed movies and series in responsive square cards.
                                val visibleMovies = remember(moviesCatalog.toList(), searchQuery, selectedMediaType) {
                                    moviesCatalog.filter { movie ->
                                        val matchesQuery = searchQuery.isBlank() ||
                                            movie.title.contains(searchQuery, ignoreCase = true) ||
                                            movie.name.contains(searchQuery, ignoreCase = true) ||
                                            movie.category.contains(searchQuery, ignoreCase = true)
                                        val matchesType = when (selectedMediaType) {
                                            "الأفلام" -> !movie.isSeries
                                            "المسلسلات" -> movie.isSeries
                                            else -> true
                                        }
                                        matchesQuery && matchesType
                                    }
                                }
                                if (visibleMovies.isEmpty()) {
                                    Box(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = if (isDark) DarkTextSecondary else Color(0xFF94A3B8), modifier = Modifier.size(34.dp))
                                            Text(
                                                text = if (searchQuery.isBlank()) "لا توجد أفلام أو مسلسلات حالياً" else "لا توجد نتائج مطابقة",
                                                fontSize = 12.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                            )
                                            Text(
                                                text = "تُضاف مكتبة الأفلام والمسلسلات من تطبيق الأدمن عبر ملفات M3U.",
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
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        contentPadding = PaddingValues(bottom = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        gridItems(visibleMovies, key = { it.id }) { movie ->
                                            val isCurrent = movie.streamUrl == currentMovie.streamUrl
                                            Surface(
                                                onClick = { playSelectedMovie(movie) },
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
                                                        if (movie.poster.isNotBlank()) {
                                                            AsyncImage(
                                                                model = movie.poster,
                                                                contentDescription = movie.title,
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                        } else {
                                                            Icon(Icons.Default.Movie, contentDescription = null, tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB), modifier = Modifier.size(30.dp))
                                                        }
                                                        Surface(
                                                            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp),
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = Color(0xCC0F172A)
                                                        ) {
                                                            Text(
                                                                if (movie.isSeries) "مسلسل" else "فيلم",
                                                                fontSize = 9.sp,
                                                                fontFamily = TajawalFontFamily,
                                                                fontWeight = FontWeight.Bold,
                                                                color = Color.White,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                        if (isCurrent) {
                                                            Icon(Icons.Default.Equalizer, contentDescription = "مشغل الآن", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                                                        }
                                                    }
                                                    Text(
                                                        text = movie.title,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = if (isCurrent) (if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                    )
                                                    Text(
                                                        text = movie.category,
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

                        // 4B. CHAT SUB-VIEW (Identical layout to YouTube room)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.CHAT -> {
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
                                                            tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                        Text(
                                                            text = msg.text,
                                                            fontSize = 10.sp,
                                                            fontFamily = TajawalFontFamily,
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
                                                        color = if (msg.isMe) {
                                                            if (msg.imageUrl != null) Color(0xFF60A5FA).copy(alpha = 0.35f) else Color(0xFF1D4ED8)
                                                        } else {
                                                            if (isDark) DarkBorder else Color(0xFFE2E8F0)
                                                        }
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
                                                                color = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                                                fontFamily = TajawalFontFamily,
                                                                modifier = if (msg.imageUrl != null) Modifier.padding(horizontal = 4.dp, vertical = 2.dp) else Modifier
                                                            )
                                                            Spacer(modifier = Modifier.height(2.dp))
                                                        }
                                                        if (msg.imageUrl != null) {
                                                            AsyncImage(
                                                                model = msg.imageUrl,
                                                                contentDescription = "صورة",
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .heightIn(max = 180.dp)
                                                                    .clip(RoundedCornerShape(8.dp))
                                                            )
                                                            Spacer(modifier = Modifier.height(3.dp))
                                                        }
                                                        if (!msg.audioUrl.isNullOrBlank()) {
                                                            MoviesRoomVoiceBubble(
                                                                audioUrl = msg.audioUrl,
                                                                durationSec = msg.audioDurationSec,
                                                                isMe = msg.isMe,
                                                                timeStr = msg.time,
                                                                isDark = isDark
                                                            )
                                                        } else {
                                                            if (msg.text.isNotBlank() && msg.text != "📷 صورة") {
                                                                Text(
                                                                    text = msg.text,
                                                                    fontSize = 12.sp,
                                                                    fontFamily = TajawalFontFamily,
                                                                    color = if (msg.isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)),
                                                                    lineHeight = 16.sp,
                                                                    modifier = if (msg.imageUrl != null) Modifier.padding(horizontal = 4.dp) else Modifier
                                                                )
                                                                Spacer(modifier = Modifier.height(2.dp))
                                                            }
                                                            Text(
                                                                text = msg.time,
                                                                fontSize = 8.sp,
                                                                fontFamily = TajawalFontFamily,
                                                                color = if (msg.isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)),
                                                                modifier = Modifier
                                                                    .align(if (msg.isMe) Alignment.Start else Alignment.End)
                                                                    .then(if (msg.imageUrl != null) Modifier.padding(horizontal = 4.dp, vertical = 1.dp) else Modifier)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Integrated Message Input Bar
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                    shadowElevation = 1.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp)
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val myUser = roomUsers.find { it.id == currentUserId }
                                        val isChatMuted = isStealthMode || (myUser?.isMutedChat == true)

                                        if (isRecordingAudioNote) {
                                            IconButton(
                                                onClick = { stopRoomAudioNoteRecording(false) },
                                                modifier = Modifier.size(28.dp)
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
                                                    .padding(horizontal = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .background(Color(0xFFEF4444), CircleShape)
                                                )
                                                val recMin = audioRecordSeconds / 60
                                                val recSec = audioRecordSeconds % 60
                                                Text(
                                                    text = "تسجيل بصمة... %02d:%02d".format(recMin, recSec),
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFFDC2626)
                                                )
                                            }
                                            IconButton(
                                                onClick = { stopRoomAudioNoteRecording(true) },
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .background(Color(0xFF2563EB), CircleShape)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Send,
                                                    contentDescription = "إرسال البصمة",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        } else {
                                            // Attach Image button
                                            IconButton(
                                                onClick = {
                                                    if (isStealthMode) {
                                                        Toast.makeText(context, "وضع التخفي مفعّل: لا يمكنك الكتابة 👻", Toast.LENGTH_SHORT).show()
                                                    } else if (!isChatMuted) {
                                                        imagePickerLauncher.launch("image/*")
                                                    } else {
                                                        Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp),
                                                enabled = !isChatMuted
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Image,
                                                    contentDescription = "صورة",
                                                    tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }

                                            // Voice Note ("بصمة صوتية") button
                                            if (isSendingAudioNote) {
                                                Box(
                                                    modifier = Modifier.size(28.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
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
                                                    modifier = Modifier.size(28.dp),
                                                    enabled = !isChatMuted
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.GraphicEq,
                                                        contentDescription = "بصمة صوتية",
                                                        tint = Color(0xFF10B981),
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                            }

                                            // Intercom / Voice button
                                            IconButton(
                                                onClick = { toggleIntercomWithPermission() },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone,
                                                    contentDescription = "صوت",
                                                    tint = if (isIntercomTalking) Color(0xFF10B981) else (if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)),
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }

                                            // Message Input Field
                                            Box(
                                                modifier = Modifier.weight(1f),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                if (chatInputText.isEmpty()) {
                                                    Text(
                                                        text = if (isStealthMode) "وضع التخفي: القراءة والمشاهدة فقط 👻" else if (isChatMuted) "تم تقييد الدردشة لك 🔇" else "اكتب رسالة...",
                                                        fontSize = 12.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
                                                    )
                                                }
                                                BasicTextField(
                                                    value = chatInputText,
                                                    onValueChange = { chatInputText = it },
                                                    enabled = !isChatMuted,
                                                    singleLine = true,
                                                    textStyle = TextStyle(
                                                        fontSize = 12.sp,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                        fontFamily = TajawalFontFamily
                                                    ),
                                                    cursorBrush = SolidColor(if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                                    keyboardActions = KeyboardActions(onSend = {
                                                        val text = chatInputText.trim()
                                                        if (text.isNotEmpty() && !isChatMuted && !isStealthMode) {
                                                            chatMessages.add(
                                                                MoviesChatMessage(
                                                                    id = System.currentTimeMillis().toString(),
                                                                    sender = currentUserName,
                                                                    text = text,
                                                                    time = "الآن",
                                                                    isMe = true
                                                                )
                                                            )
                                                            syncSocket.broadcastChatMessage(text)
                                                            chatInputText = ""
                                                        }
                                                    }),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }

                                            // Compact Send Button
                                            AnimatedVisibility(visible = chatInputText.trim().isNotEmpty() && !isStealthMode) {
                                                IconButton(
                                                    onClick = {
                                                        val text = chatInputText.trim()
                                                        if (text.isNotEmpty() && !isChatMuted && !isStealthMode) {
                                                            chatMessages.add(
                                                                MoviesChatMessage(
                                                                    id = System.currentTimeMillis().toString(),
                                                                    sender = currentUserName,
                                                                    text = text,
                                                                    time = "الآن",
                                                                    isMe = true
                                                                )
                                                            )
                                                            syncSocket.broadcastChatMessage(text)
                                                            chatInputText = ""
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .background(Color(0xFF2563EB), CircleShape),
                                                    enabled = !isChatMuted
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Send,
                                                        contentDescription = "إرسال",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 4C. CAMERAS SUB-VIEW (Free layout side-by-side)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.CAMERAS -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopStart
                            ) {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // 1. Local User's Camera Box (hidden in stealth mode)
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
                                                    .background(if (isCameraActive) Color.Black else (if (isDark) DarkSurface else Color(0xFFF1F5F9)))
                                                    .border(
                                                        2.dp,
                                                        if (isCameraActive) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                                                        activeBoxShape
                                                    )
                                                    .clickable(enabled = isCameraActive) {
                                                        isFrontCamera = !isFrontCamera
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                        syncSocket.broadcastCameraState(true, isFrontCamera)
                                                        Toast.makeText(
                                                            context,
                                                            if (isFrontCamera) "تحويل إلى الكاميرا الأمامية 🤳" else "تحويل إلى الكاميرا الخلفية 📸",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    },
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

                                                    // Top-Start: Direct ON/OFF Button inside the box
                                                    IconButton(
                                                        onClick = {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            toggleCameraWithPermission()
                                                        },
                                                        modifier = Modifier
                                                            .align(Alignment.TopStart)
                                                            .padding(3.dp)
                                                            .size(24.dp)
                                                            .background(Color(0xD9DC2626), CircleShape)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.VideocamOff,
                                                            contentDescription = "إطفاء الكاميرا",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }

                                                    // Top-End: Flip indicator/button
                                                    IconButton(
                                                        onClick = {
                                                            isFrontCamera = !isFrontCamera
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                            syncSocket.broadcastCameraState(true, isFrontCamera)
                                                            Toast.makeText(
                                                                context,
                                                                if (isFrontCamera) "تحويل إلى الكاميرا الأمامية 🤳" else "تحويل إلى الكاميرا الخلفية 📸",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        },
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(3.dp)
                                                            .size(24.dp)
                                                            .background(Color(0xB3000000), CircleShape)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.FlipCameraAndroid,
                                                            contentDescription = "تبديل الكاميرا",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }

                                                    // Bottom name tag
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = Color(0xCC000000),
                                                        modifier = Modifier
                                                            .align(Alignment.BottomCenter)
                                                            .padding(bottom = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = if (isFrontCamera) "أنت (أمامي) 🤳" else "أنت (خلفي) 📸",
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                } else {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(Color(0xFF2563EB).copy(alpha = 0.12f)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(30.dp)
                                                                .background(Color(0xFF2563EB).copy(alpha = 0.22f), CircleShape),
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
                                                        modifier = Modifier
                                                            .align(Alignment.BottomCenter)
                                                            .padding(bottom = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = "أنت",
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // 2. All Other Room Participants' Cameras Side-by-Side
                                    items(roomUsers.filter { it.id != currentUserId }) { participant ->
                                        val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision
                                        val isCamOpen = participant.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(participant.id)
                                        val isVideoReady = ZegoCallManager.isWatchPartyVideoReady(participant.id)
                                        Box(
                                            modifier = Modifier
                                                .size(cameraBoxSize.sizeDp)
                                                .clip(activeBoxShape)
                                                .background(if (isCamOpen) Color(0xFF0F172A) else Color(0xFFF8FAFC))
                                                .border(
                                                    2.dp,
                                                    if (participant.isSpeaking) Color(0xFF10B981) else if (isCamOpen) Color(0xFF93C5FD) else Color(0xFFE2E8F0),
                                                    activeBoxShape
                                                ),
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
                                                                .size(34.dp)
                                                                .background(participant.avatarBg, CircleShape),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(
                                                                text = participant.name.take(1),
                                                                color = Color.White,
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 13.sp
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
                                                }
                                            } else {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(28.dp)
                                                            .background(participant.avatarBg.copy(alpha = 0.2f), CircleShape),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = participant.name.take(1),
                                                            color = participant.avatarBg,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                    Text(
                                                        text = "مغلقة",
                                                        fontSize = 8.sp,
                                                        color = Color(0xFF94A3B8),
                                                        fontFamily = TajawalFontFamily
                                                    )
                                                }
                                            }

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
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 4D. INTERCOM / WALKIE-TALKIE SUB-VIEW (Zego + Loudspeaker)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.INTERCOM -> {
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
                                    fontFamily = TajawalFontFamily,
                                    color = if (isIntercomTalking) Color(0xFF10B981) else Color(0xFF1E3A8A)
                                )
                                Text(
                                    text = "الصوت مباشر من السماعة الخارجية لجميع المتواجدين (Zego Audio Engine)",
                                    fontSize = 10.sp,
                                    color = Color(0xFF64748B),
                                    fontFamily = TajawalFontFamily
                                )

                                // Mic Sensitivity Slider Card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "حساسية وقوة التقاط الميكروفون",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                            Text(
                                                text = "${(micSensitivity * 100).toInt()}%",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF10B981)
                                            )
                                        }
                                        Slider(
                                            value = micSensitivity,
                                            onValueChange = { micSensitivity = it },
                                            valueRange = 0.5f..1.5f,
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFF10B981),
                                                activeTrackColor = Color(0xFF10B981),
                                                inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFD1FAE5)
                                            )
                                        )
                                    }
                                }

                                ZegoLiveDiagnosticsCard(
                                    context = context,
                                    roomId = zegoAudioRoomId,
                                    roomType = "movies",
                                    isDark = isDark
                                )
                            }
                        }

                        // ----------------------------------------------------
                        // 4E. USERS SUB-VIEW (Free unboxed participant list)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.USERS -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(roomUsers, key = { it.id }) { user ->
                                    val isSelected = selectedUserForPermissions?.id == user.id
                                    val isMe = user.id == currentUserId
                                    val canManage = (isHost || isAppOwner) && !isMe

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedUserForPermissions = if (isSelected) null else user
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(38.dp)
                                                        .background(user.avatarBg, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = user.name.take(1),
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp
                                                    )
                                                    if (user.isSpeaking) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(10.dp)
                                                                .align(Alignment.BottomEnd)
                                                                .background(Color(0xFF10B981), CircleShape)
                                                                .border(1.5.dp, if (isDark) DarkSurface else Color.White, CircleShape)
                                                        )
                                                    }
                                                }
                                                Column {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = user.name,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                        )
                                                        if (user.isSpeaking) {
                                                            Text(
                                                                text = "🎙️ يتحدث",
                                                                fontSize = 9.sp,
                                                                color = Color(0xFF10B981),
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = user.role,
                                                        fontSize = 10.sp,
                                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                        fontFamily = TajawalFontFamily
                                                    )
                                                }
                                            }

                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                if (user.isMutedVoice) {
                                                    Icon(Icons.Default.MicOff, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(15.dp))
                                                }
                                                if (user.canChangeVideo) {
                                                    Icon(Icons.Default.SmartDisplay, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(15.dp))
                                                }
                                                if (canManage || isMe) {
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                        contentDescription = "خيارات",
                                                        tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }

                                        AnimatedVisibility(visible = isSelected) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 6.dp, start = 48.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                if (canManage) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        InlinePermissionChip(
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
                                                        InlinePermissionChip(
                                                            label = if (user.canChangeVideo) "منع الفيديو 🔒" else "سماح بالفيديو 🎬",
                                                            icon = Icons.Default.SmartDisplay,
                                                            color = if (user.canChangeVideo) Color(0xFFDC2626) else Color(0xFF10B981),
                                                            modifier = Modifier.weight(1f),
                                                            onClick = {
                                                                val updated = user.copy(canChangeVideo = !user.canChangeVideo)
                                                                val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                if (idx >= 0) roomUsers[idx] = updated
                                                                syncSocket.broadcastMemberAction(user.id, if (updated.canChangeVideo) "ALLOW_VIDEO" else "RESTRICT_VIDEO")
                                                                Toast.makeText(context, "تم تعديل صلاحية الفيديو لـ ${user.name}", Toast.LENGTH_SHORT).show()
                                                            }
                                                        )
                                                    }
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        InlinePermissionChip(
                                                            label = if (user.isMutedVoice) "تشغيل المايك 🎙️" else "كتم المايك 🔇",
                                                            icon = if (user.isMutedVoice) Icons.Default.Mic else Icons.Default.MicOff,
                                                            color = Color(0xFFD97706),
                                                            modifier = Modifier.weight(1f),
                                                            onClick = {
                                                                val updated = user.copy(isMutedVoice = !user.isMutedVoice)
                                                                val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                if (idx >= 0) roomUsers[idx] = updated
                                                                syncSocket.broadcastMemberAction(user.id, if (updated.isMutedVoice) "MUTE_VOICE" else "UNMUTE_VOICE")
                                                                Toast.makeText(context, "تم تغيير حالة المايكروفون", Toast.LENGTH_SHORT).show()
                                                            }
                                                        )
                                                        InlinePermissionChip(
                                                            label = if (user.isMutedChat) "سماح بالدردشة 💬" else "حظر الدردشة 🚫",
                                                            icon = Icons.Default.ChatBubbleOutline,
                                                            color = Color(0xFF9333EA),
                                                            modifier = Modifier.weight(1f),
                                                            onClick = {
                                                                val updated = user.copy(isMutedChat = !user.isMutedChat)
                                                                val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                if (idx >= 0) roomUsers[idx] = updated
                                                                syncSocket.broadcastMemberAction(user.id, if (updated.isMutedChat) "MUTE_CHAT" else "UNMUTE_CHAT")
                                                                Toast.makeText(context, "تم تعديل صلاحية الدردشة", Toast.LENGTH_SHORT).show()
                                                            }
                                                        )
                                                    }
                                                    InlinePermissionChip(
                                                        label = "طرد العضو من الغرفة 🚪",
                                                        icon = Icons.Default.ExitToApp,
                                                        color = Color(0xFFEF4444),
                                                        modifier = Modifier.fillMaxWidth(),
                                                        onClick = {
                                                            roomUsers.removeAll { it.id == user.id }
                                                            syncSocket.broadcastMemberAction(user.id, "KICK")
                                                            selectedUserForPermissions = null
                                                            Toast.makeText(context, "تم طرد ${user.name} من الغرفة", Toast.LENGTH_SHORT).show()
                                                        }
                                                    )
                                                } else if (isMe) {
                                                    InlinePermissionChip(
                                                        label = "مغادرة الغرفة 🚪",
                                                        icon = Icons.Default.Logout,
                                                        color = Color(0xFFEF4444),
                                                        modifier = Modifier.fillMaxWidth(),
                                                        onClick = { isExitConfirmDialogOpen = true }
                                                    )
                                                } else {
                                                    InlinePermissionChip(
                                                        label = "إرسال تحية 👋",
                                                        icon = Icons.Default.WavingHand,
                                                        color = Color(0xFF2563EB),
                                                        modifier = Modifier.fillMaxWidth(),
                                                        onClick = {
                                                            if (isStealthMode) {
                                                                Toast.makeText(context, "وضع التخفي مفعّل: لا يمكنك إرسال رسائل 👻", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                val text = "مرحباً يا ${user.name}! 👋"
                                                                chatMessages.add(MoviesChatMessage(System.currentTimeMillis().toString(), currentUserName, text, "الآن", true))
                                                                syncSocket.broadcastChatMessage(text)
                                                                selectedUserForPermissions = null
                                                                Toast.makeText(context, "تم إرسال التحية بنجاح", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        HorizontalDivider(
                                            thickness = 0.5.dp,
                                            color = if (isDark) DarkBorder else Color(0xFFF1F5F9),
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 4F. SETTINGS SUB-VIEW (Controls, Intercom, Cameras, Exit)
                        // ----------------------------------------------------
                        MoviesRoomSubTab.SETTINGS -> {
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
                                                    imageVector = Icons.Default.MeetingRoom,
                                                    contentDescription = null,
                                                    tint = Color(0xFF2563EB),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = roomTitle,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isHost) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9))
                                            ) {
                                                Text(
                                                    text = if (isHost) "مضيف الغرفة 👑" else "عضو متصل 👤",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isHost) Color(0xFF2563EB) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "معرّف الغرفة: $roomId • كود الانضمام: $roomCode",
                                            fontSize = 10.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                }

                                // 2. Video Playback & Seek Controls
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
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(
                                                    imageVector = Icons.Default.FastForward,
                                                    contentDescription = null,
                                                    tint = Color(0xFFDC2626),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = "التحكم في تشغيل وتقديم وتأخير الفلم",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                            }
                                            Text(
                                                text = "${formatTime(currentPositionSec)} / ${formatTime(totalDurationSec)}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDC2626)
                                            )
                                        }

                                        // Seek Slider
                                        Slider(
                                            value = currentPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)),
                                            onValueChange = { currentPositionSec = it },
                                            onValueChangeFinished = { performSeek(currentPositionSec) },
                                            valueRange = 0f..totalDurationSec.coerceAtLeast(1f),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFFDC2626),
                                                activeTrackColor = Color(0xFFDC2626),
                                                inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFFEE2E2)
                                            )
                                        )

                                        // Playback Action Buttons Row
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // Rewind 10s
                                            PlaybackControlButton(
                                                icon = Icons.Default.Replay10,
                                                label = "-10 ثوانٍ",
                                                color = if (isDark) DarkTextPrimary else Color(0xFF475569),
                                                onClick = { performSeek(currentPositionSec - 10f) }
                                            )

                                            // Play / Pause Toggle
                                            PlaybackControlButton(
                                                icon = if (isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                                                label = if (isPlaying) "إيقاف مؤقت" else "تشغيل",
                                                color = if (isPlaying) Color(0xFFDC2626) else Color(0xFF10B981),
                                                isLarge = true,
                                                onClick = { togglePlayback() }
                                            )

                                            // Fast Forward 10s
                                            PlaybackControlButton(
                                                icon = Icons.Default.Forward10,
                                                label = "+10 ثوانٍ",
                                                color = if (isDark) DarkTextPrimary else Color(0xFF475569),
                                                onClick = { performSeek(currentPositionSec + 10f) }
                                            )

                                            // Restart from beginning
                                            PlaybackControlButton(
                                                icon = Icons.Default.Replay,
                                                label = "من البداية",
                                                color = Color(0xFF2563EB),
                                                onClick = { performSeek(0f) }
                                            )
                                        }

                                        // Volume Slider
                                        Column(modifier = Modifier.padding(top = 4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Icon(
                                                        imageVector = if (videoVolume == 0f) Icons.Default.VolumeOff else if (videoVolume > 0.5f) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                                        contentDescription = null,
                                                        tint = Color(0xFF2563EB),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        text = "مستوى صوت الفلم",
                                                        fontSize = 11.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                    )
                                                }
                                                Text(
                                                    text = "${(videoVolume * 100).toInt()}%",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF2563EB)
                                                )
                                            }
                                            Slider(
                                                value = videoVolume,
                                                onValueChange = { newVol ->
                                                    videoVolume = newVol
                                                    val volInt = (newVol * 100).toInt().coerceIn(0, 100)
                                                    webViewRef?.evaluateJavascript(
                                                        "if (typeof setPlayerVolume === 'function') { setPlayerVolume($volInt); }",
                                                        null
                                                    )
                                                },
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                                )
                                            )
                                        }

                                        // Sync banner
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isDark) Color(0xFF052E16) else Color(0xFFF0FDF4),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF14532D) else Color(0xFFBBF7D0)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Bolt,
                                                    contentDescription = null,
                                                    tint = Color(0xFF16A34A),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "المزامنة الحقيقية نشطة: أي تقديم أو تأخير أو إيقاف يطبق فوراً على جميع المتواجدين.",
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D)
                                                )
                                            }
                                        }
                                    }
                                }

                                // 3. Walkie-Talkie Settings Card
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
                                                text = "إعدادات صوت الهوكي توكي الاحترافية 🎙️",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }

                                        SettingsSwitchRow(
                                            title = "إلغاء الضوضاء الذكي (AI Noise Suppression)",
                                            subtitle = "تصفية صوت الرياح والتشويش المحيط بالميكروفون",
                                            checked = isNoiseSuppressionEnabled,
                                            isDark = isDark,
                                            onCheckedChange = {
                                                isNoiseSuppressionEnabled = it
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                Toast.makeText(context, if (it) "تم تفعيل إلغاء الضوضاء" else "تم تعطيل إلغاء الضوضاء", Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        SettingsSwitchRow(
                                            title = "مانع الصدى الصوتي (Echo Cancellation - AEC)",
                                            subtitle = "منع ارتداد صوت الفلم داخل الميكروفون",
                                            checked = isEchoCancellationEnabled,
                                            isDark = isDark,
                                            onCheckedChange = {
                                                isEchoCancellationEnabled = it
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                Toast.makeText(context, if (it) "تم تفعيل مانع الصدى" else "تم تعطيل مانع الصدى", Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        SettingsSwitchRow(
                                            title = "التحكم التلقائي بمستوى الصوت (Auto Gain Control)",
                                            subtitle = "موازنة علو وانخفاض صوت المتحدثين تلقائياً",
                                            checked = isAutoGainControlEnabled,
                                            isDark = isDark,
                                            onCheckedChange = {
                                                isAutoGainControlEnabled = it
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        )

                                        SettingsSwitchRow(
                                            title = "إخراج الصوت عبر مكبر الصوت الخارجي",
                                            subtitle = "صوت الهوكي توكي يخرج من مكبر الصوت الرئيسي",
                                            checked = isIntercomLoudspeaker,
                                            isDark = isDark,
                                            onCheckedChange = {
                                                isIntercomLoudspeaker = it
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                ZegoCallManager.setSpeakerEnabled(context, it)
                                                RealVoipEngine.setSpeaker(context, it)
                                                Toast.makeText(context, if (it) "مكبر الصوت الخارجي نشط" else "سماعة الأذن نشطة", Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        SettingsSwitchRow(
                                            title = "وضع الضغط للتحدث (Push-To-Talk)",
                                            subtitle = "التحدث فقط عند الاستمرار بالضغط، أو المايك المفتوح بنقرة واحدة",
                                            checked = isPushToTalkMode,
                                            isDark = isDark,
                                            onCheckedChange = {
                                                isPushToTalkMode = it
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        )

                                        Column(modifier = Modifier.padding(top = 2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "حساسية وقوة التقاط الميكروفون",
                                                    fontSize = 11.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                                Text(
                                                    text = "${(micSensitivity * 100).toInt()}%",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF10B981)
                                                )
                                            }
                                            Slider(
                                                value = micSensitivity,
                                                onValueChange = { micSensitivity = it },
                                                valueRange = 0.5f..1.5f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF10B981),
                                                    activeTrackColor = Color(0xFF10B981),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFD1FAE5)
                                                )
                                            )
                                        }
                                    }
                                }

                                // 4. Camera Settings Card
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
                                                imageVector = Icons.Default.Videocam,
                                                contentDescription = null,
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                text = "إعدادات الكاميرات والبث المرئي 📷",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                onClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    toggleCameraWithPermission()
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isCameraActive) Color(0xFFEF4444) else Color(0xFF10B981),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 8.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = if (isCameraActive) Icons.Default.VideocamOff else Icons.Default.Videocam,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = if (isCameraActive) "إيقاف كاميرتي" else "فتح كاميرتي",
                                                        fontSize = 11.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color.White
                                                    )
                                                }
                                            }

                                            Surface(
                                                onClick = {
                                                    if (isCameraActive) {
                                                        isFrontCamera = !isFrontCamera
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                        syncSocket.broadcastCameraState(true, isFrontCamera)
                                                        Toast.makeText(context, if (isFrontCamera) "كاميرا أمامية 🤳" else "كاميرا خلفية 📸", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, "يرجى فتح الكاميرا أولاً", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 8.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.FlipCameraAndroid,
                                                        contentDescription = null,
                                                        tint = if (isDark) DarkTextPrimary else Color(0xFF334155),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = if (isFrontCamera) "أمامية 🤳" else "خلفية 📸",
                                                        fontSize = 11.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF334155)
                                                    )
                                                }
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "شكل إطار مربعات الكاميرات:",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                CameraBoxShape.values().forEach { shape ->
                                                    val isShapeSelected = cameraBoxShape == shape
                                                    Surface(
                                                        onClick = { cameraBoxShape = shape },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)),
                                                        border = BorderStroke(1.dp, if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFCBD5E1)))
                                                    ) {
                                                        Text(
                                                            text = when (shape) {
                                                                CameraBoxShape.ROUNDED -> "حواف ناعمة"
                                                                CameraBoxShape.SQUARE -> "مربع"
                                                                CameraBoxShape.CIRCLE -> "دائري"
                                                            },
                                                            fontSize = 10.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isShapeSelected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 5. Exit Room Action Card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFFECACA)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(
                                                imageVector = Icons.Default.Logout,
                                                contentDescription = null,
                                                tint = Color(0xFFEF4444),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = if (isHost) "إنهاء الغرفة للمشرف" else "مغادرة الغرفة",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFFDC2626)
                                            )
                                        }
                                        Text(
                                            text = if (isHost)
                                                "بصفتك المضيف، سيؤدي خروجك إلى إغلاق الغرفة وإنهاء المشاهدة المتزامنة لجميع المشاركين."
                                            else
                                                "يمكنك مغادرة الغرفة والعودة في أي وقت عبر رابط أو كود الغرفة.",
                                            fontSize = 10.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )

                                        Surface(
                                            onClick = { isExitConfirmDialogOpen = true },
                                            shape = RoundedCornerShape(12.dp),
                                            color = Color(0xFFDC2626),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(vertical = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ExitToApp,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                    text = if (isHost && !isStealthMode) "إنهاء الغرفة وإغلاقها للجميع 🚪" else "مغادرة الغرفة الآن 🚪",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color.White
                                                )
                                            }
                                        }

                                        if (isAppOwner && !(isHost && !isStealthMode)) {
                                            Surface(
                                                onClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    MoviesRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, msg ->
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                        syncSocket.disconnect()
                                                        ZegoCallManager.stopWatchPartyCamera()
                                                        ZegoCallManager.stopPublishingAudio()
                                                        ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                                                        RealVoipEngine.stopVoipSession(context.applicationContext)
                                                        onBack()
                                                    }
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                color = Color(0xFF991B1B),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 10.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DeleteForever,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "حذف وإنهاء الغرفة نهائياً (للمدير) 🗑️",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color.White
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
            }

            // ====================================================
            // MOVIES SEARCH RESULTS POPUP MODAL (Themed Popup Matching App Design Exactly)
            // ====================================================
            if (isSearchModalOpen) {
                Dialog(
                    onDismissRequest = { isSearchModalOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = com.almahala.netplay.AppSettingsManager.composeRoomSecurePolicy()
                    )
                ) {
                    com.almahala.netplay.AppSettingsManager.EnforceSecureRoomDialogWindow()
                    val isDark = isAppInDarkTheme()
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (isDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.MovieFilter, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(22.dp))
                                    Text(
                                        text = "نتائج البحث في الأفلام والمسلسلات 🎬",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                    )
                                }
                                IconButton(onClick = { isSearchModalOpen = false }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B))
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        "ابحث عن أي فلم أو مسلسل...",
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                    fontWeight = FontWeight.Medium
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                    unfocusedTextColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                    focusedContainerColor = if (isDark) Color(0xFF0F172A) else Color(0xFFF8FAFC),
                                    unfocusedContainerColor = if (isDark) Color(0xFF0F172A) else Color(0xFFF8FAFC),
                                    focusedBorderColor = Color(0xFF2563EB),
                                    unfocusedBorderColor = if (isDark) DarkBorder else Color(0xFFCBD5E1)
                                ),
                                trailingIcon = {
                                    IconButton(onClick = { executeSearch(searchQuery) }) {
                                        Icon(Icons.Default.Search, contentDescription = "بحث", tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                    }
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { executeSearch(searchQuery) })
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            if (isSearchingMovies) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = Color(0xFF2563EB))
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(searchResults, key = { it.id }) { item ->
                                        Surface(
                                            onClick = { playSelectedMovie(item) },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isDark) Color(0xFF1E293B) else Color.White,
                                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 75.dp, height = 55.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color.Black)
                                                ) {
                                                    AsyncImage(
                                                        model = item.poster,
                                                        contentDescription = item.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = item.title,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${item.category} • ${item.year}",
                                                        fontSize = 10.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextSecondary else Color(0xFF475569)
                                                    )
                                                }
                                                Icon(Icons.Default.PlayArrow, contentDescription = "تشغيل", tint = Color(0xFF2563EB), modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ====================================================
            // EXIT ROOM CONFIRMATION DIALOG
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
                    val isDark = isAppInDarkTheme()
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .clip(RoundedCornerShape(22.dp)),
                        shape = RoundedCornerShape(22.dp),
                        color = if (isDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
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
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = if (isHost)
                                    "سيتم إغلاق الغرفة للجميع وإنهاء المشاهدة المتزامنة."
                                else
                                    "يمكنك العودة للانضمام إلى الغرفة لاحقاً.",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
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
                                        containerColor = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9),
                                        contentColor = if (isDark) DarkTextPrimary else Color(0xFF334155)
                                    ),
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1))
                                ) {
                                    Text(
                                        text = "لا",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily
                                    )
                                }

                                Button(
                                    onClick = {
                                        isExitConfirmDialogOpen = false
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (isHost && !isStealthMode) {
                                            MoviesRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, _ -> }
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
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }

                            if (isAppOwner && !(isHost && !isStealthMode)) {
                                Button(
                                    onClick = {
                                        isExitConfirmDialogOpen = false
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        MoviesRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, msg ->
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
// HELPER COMPOSABLE SUB-COMPONENTS
// ----------------------------------------------------
@Composable
private fun InlinePermissionChip(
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
                fontFamily = TajawalFontFamily,
                color = color
            )
        }
    }
}

@Composable
private fun MoviesDockIconButton(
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
private fun PlaybackControlButton(
    icon: ImageVector,
    label: String,
    color: Color,
    isLarge: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(if (isLarge) 46.dp else 36.dp)
                .background(color.copy(alpha = 0.12f), CircleShape)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = color,
                modifier = Modifier.size(if (isLarge) 28.dp else 20.dp)
            )
        }
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = TajawalFontFamily,
            color = Color(0xFF64748B)
        )
    }
}

@Composable
private fun SettingsSwitchRow(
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
                fontFamily = TajawalFontFamily,
                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
            )
            Text(
                text = subtitle,
                fontSize = 9.sp,
                fontFamily = TajawalFontFamily,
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
private fun MoviesRoomVoiceBubble(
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
    val subColor = if (isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF64748B))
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
                    fontFamily = TajawalFontFamily,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

