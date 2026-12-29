package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.view.TextureView
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

// ----------------------------------------------------
// 1. DATA MODELS & ENUMS FOR TV CHANNELS ROOM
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
    val avatarColor: Color = Color(0xFF0284C7),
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
    val avatarBg: Color = Color(0xFF0284C7),
    val canChangeVideo: Boolean = true,
    val isMutedVoice: Boolean = false,
    val isMutedChat: Boolean = false
)

// ----------------------------------------------------
// 2. MAIN COMPOSABLE: TvChannelsRoomScreen (YouTube Room Parity)
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvChannelsRoomScreen(
    roomId: String = "tv_main_sports",
    initialStreamUrl: String = "https://live.kwikmotion.com/smcquranlive/quranradiolive/playlist.m3u8",
    roomTitle: String = "بث القنوات الفضائية والرياضية",
    roomCode: String = "#TV-SPORTS",
    isStealthMode: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    AppSettingsManager.EnforceRoomScreenshotProtection()

    val localView = LocalView.current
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
        if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context).ifBlank { "مشاهد المحلة" }
    }
    val currentUserEmail = remember { UserManager.getCurrentUser(context)?.email.orEmpty() }
    val userAliases = remember(currentUserId, currentUserName, currentUserEmail) {
        listOf(currentUserId, currentUserName, currentUserEmail).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
    val currentUserAvatar = remember(currentUserId, currentUserName) {
        UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, currentUserId, currentUserName)
    }
    val isAppOwner = remember { TvChannelsRoomManager.isAppOwner(context) }
    var serverRoomHostId by remember(roomId) { mutableStateOf("") }
    var serverRoomHostName by remember(roomId) { mutableStateOf("") }
    var serverRoomPrivacyMode by remember(roomId) {
        val localMatch = TvChannelsRoomManager.activeRealRooms.find { it.roomId == roomId }
            ?: TvChannelsRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }
        mutableStateOf(localMatch?.privacyMode ?: RoomPrivacyMode.PUBLIC)
    }
    val isHost = remember(roomId, currentUserId, currentUserName, serverRoomHostId, serverRoomHostName, isStealthMode) {
        if (isStealthMode) false
        else {
            val activeMatch = TvChannelsRoomManager.activeRealRooms.find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, true))
            } == true
            val localMatch = TvChannelsRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, true))
            } == true
            isAppOwner ||
                activeMatch ||
                localMatch ||
                (serverRoomHostId.isNotBlank() && serverRoomHostId.equals(currentUserId, true)) ||
                (serverRoomHostName.isNotBlank() && serverRoomHostName.equals(currentUserName, true))
        }
    }
    val zegoAudioRoomId = remember(roomId) { roomId.trim().ifBlank { "tv_main_sports" } }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }

    // UI States
    var activeSubTab by remember(roomId) { mutableStateOf(TvRoomSubTab.PLAYER) }
    var isPlayerExpanded by remember(roomId) { mutableStateOf(false) }
    var isFullscreenPlay by remember(roomId) { mutableStateOf(false) }
    var isFullscreenFillScreen by remember(roomId) { mutableStateOf(FullscreenHudPrefs.fillScreen(context)) }
    LaunchedEffect(isFullscreenPlay, isFullscreenFillScreen) {
        MediaStreamPlaybackHolder.setFullscreenFill(isFullscreenPlay && isFullscreenFillScreen)
    }
    DisposableEffect(Unit) {
        onDispose { MediaStreamPlaybackHolder.setFullscreenFill(false) }
    }
    var isWebViewMounted by remember(roomId) { mutableStateOf(false) }
    var isRoomDisposed by remember(roomId) { mutableStateOf(false) }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var unreadChatCount by remember(roomId) { mutableIntStateOf(0) }
    val webViewRefHolder = remember(roomId) { AtomicReference<WebView?>(null) }
    val textureViewRefHolder = remember(roomId) { AtomicReference<TextureView?>(null) }

    LaunchedEffect(roomId, isHost) {
        MediaStreamPlaybackHolder.ensureRoomSession(
            context = context,
            roomId = roomId,
            roomTitle = roomTitle,
            kind = MediaStreamRoomKind.TV,
            isHost = isHost
        )
        if (!MediaStreamPlaybackHolder.isHoldingRoom(roomId, MediaStreamRoomKind.TV) ||
            MediaStreamPlaybackHolder.currentStreamUrl.isBlank()
        ) {
            val urlToPlay = initialStreamUrl.ifBlank { TvChannelsRoomManager.DEFAULT_TV_CHANNELS.firstOrNull()?.streamUrl.orEmpty() }
            if (urlToPlay.isNotBlank()) {
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = urlToPlay,
                    title = roomTitle.ifBlank { "بث القنوات الفضائية" },
                    autoPlay = true,
                    liveHint = true
                )
            }
        }
    }

    val currentStreamUrl = MediaStreamPlaybackHolder.currentStreamUrl
    val isPlaying = MediaStreamPlaybackHolder.isPlaying
    val videoVolume = MediaStreamPlaybackHolder.userVolume
    val currentPositionSec = MediaStreamPlaybackHolder.currentPositionSec
    val totalDurationSec = MediaStreamPlaybackHolder.totalDurationSec
    val shareVideoAudioEnabled = MediaStreamPlaybackHolder.shareVideoAudioEnabled
    var isScrubbingVideoSlider by remember { mutableStateOf(false) }
    var sliderScrubSec by remember { mutableFloatStateOf(0f) }
    val displayPositionSec = if (isScrubbingVideoSlider) sliderScrubSec else currentPositionSec

    // TV Channels Catalog (Admin M3U Feed + Worker Channels + Defaults)
    val channelsCatalog = remember {
        mutableStateListOf<TvChannelItem>().apply { addAll(TvChannelsRoomManager.DEFAULT_TV_CHANNELS) }
    }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("الكل") }
    var isSearchingChannels by remember { mutableStateOf(false) }

    fun loadChannels(q: String = searchQuery, cat: String = selectedCategory) {
        isSearchingChannels = true
        TvChannelsRoomManager.searchChannelsFromCloudflare(context, q, cat) { list ->
            isSearchingChannels = false
            if (list.isNotEmpty()) {
                channelsCatalog.clear()
                channelsCatalog.addAll(list)
                if (MediaStreamPlaybackHolder.currentStreamUrl.isBlank()) {
                    val first = list.first()
                    MediaStreamPlaybackHolder.selectAndLoadStream(
                        context = context,
                        roomId = roomId,
                        streamUrl = first.streamUrl,
                        title = first.title,
                        posterUrl = first.logo,
                        autoPlay = true,
                        liveHint = true
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        loadChannels("", "الكل")
    }

    // Voice / Camera / Chat states
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }
    var hasJoinedZegoAudio by remember(roomId) { mutableStateOf(false) }
    var hasRequestedBtConnectThisSession by remember { mutableStateOf(false) }

    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf(CameraBoxShape.ROUNDED) }
    var cameraLayoutMode by remember { mutableStateOf(YouTubeCameraLayoutMode.ALL_SMALL) }
    var isCameraSettingsOpen by remember { mutableStateOf(false) }
    var individuallyExpandedUserId by remember(roomId) { mutableStateOf<String?>(null) }
    val locallyMutedAudioIds = remember { mutableStateMapOf<String, Boolean>() }

    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }
    var isSendingImage by remember { mutableStateOf(false) }

    var selectedUserId by remember { mutableStateOf<String?>(null) }
    var isInviteFriendsDialogOpen by remember { mutableStateOf(false) }
    var friendsForInvite by remember {
        mutableStateOf(CloudflareClient.getLocalFriends(context).filter { !it.isBlocked })
    }
    var isLoadingInviteFriends by remember { mutableStateOf(false) }
    val invitedFriendIds = remember(roomId) { mutableStateListOf<String>() }

    var grantedVideoControl by remember(roomId) { mutableStateOf(false) }
    var grantedModerator by remember(roomId) { mutableStateOf(false) }

    val roomUsers = remember(roomId) {
        mutableStateListOf<YouTubeRoomUser>().apply {
            if (!isStealthMode) {
                add(
                    YouTubeRoomUser(
                        id = currentUserId,
                        name = currentUserName,
                        role = if (isHost) "مضيف الغرفة 👑" else if (isAppOwner) "مالك التطبيق 🛡️" else "مشاهد",
                        isHost = isHost,
                        isOnline = true,
                        isSpeaking = false,
                        hasCameraActive = false,
                        isFrontCamera = true,
                        avatarBg = Color(0xFF0284C7),
                        canChangeVideo = isHost || isAppOwner,
                        avatarUrl = currentUserAvatar
                    )
                )
            }
        }
    }

    val myMemberRecord = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }
    val hasPlaybackPermission = !isStealthMode && (isHost || isAppOwner || grantedVideoControl || grantedModerator || (myMemberRecord?.canChangeVideo == true))

    val chatMessages = remember(roomId) {
        mutableStateListOf(
            YouTubeChatMessage(
                id = "sys_welcome_${roomId}",
                sender = "النظام",
                text = "مرحباً بك في $roomTitle! البث المباشر والدردشة متزامنان ⚡",
                time = "الآن",
                isMe = false,
                avatarColor = Color(0xFF0284C7)
            )
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(activeSubTab) { if (activeSubTab == TvRoomSubTab.CHAT) unreadChatCount = 0 }
    LaunchedEffect(chatMessages.size, activeSubTab) {
        if (activeSubTab == TvRoomSubTab.CHAT && chatMessages.isNotEmpty()) {
            try { chatListState.animateScrollToItem(chatMessages.size - 1) } catch (_: Throwable) {}
        }
    }

    LaunchedEffect(isCameraActive, isFrontCamera, isIntercomTalking, micSensitivity) {
        val currentVoiceLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
        val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
        if (idx >= 0) {
            roomUsers[idx] = roomUsers[idx].copy(
                hasCameraActive = isCameraActive,
                isFrontCamera = isFrontCamera,
                isSpeaking = isIntercomTalking,
                voiceLevel = currentVoiceLevel
            )
        }
    }

    LaunchedEffect(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled) {
        ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
    }

    fun upsertRemoteUser(
        uId: String,
        uName: String,
        role: String = "مشاهد",
        hasCam: Boolean? = null,
        isFront: Boolean? = null,
        isTalking: Boolean? = null,
        voiceLevel: Float? = null,
        avatarUrl: String = "",
        canChangeVideo: Boolean? = null
    ) {
        if (uId.isBlank() || uId.equals(currentUserId, ignoreCase = true) || uId == "server" || uId.startsWith("stealth_")) return
        val safeName = uName.ifBlank { "مشاهد" }
        if (avatarUrl.isNotBlank()) CloudflareClient.cacheUserAvatar(context, uId, safeName, avatarUrl)
        val friendAvatar = friendsForInvite.find {
            it.id.equals(uId, true) || (safeName != "مشاهد" && (it.name.equals(safeName, true) || it.username.equals(safeName, true)))
        }?.avatarUrl.orEmpty()
        val resolvedAvatar = avatarUrl.ifBlank { friendAvatar }.ifBlank { CloudflareClient.getCachedUserAvatar(context, uId, safeName) }
        val idx = roomUsers.indexOfFirst { it.id.equals(uId, true) }
        val palette = listOf(Color(0xFF0284C7), Color(0xFF7C3AED), Color(0xFF059669), Color(0xFFD97706), Color(0xFFDB2777))
        val avatarColor = palette[kotlin.math.abs(uId.lowercase().hashCode()) % palette.size]
        if (idx >= 0) {
            val prev = roomUsers[idx]
            roomUsers[idx] = prev.copy(
                name = if (safeName != "مشاهد") safeName else prev.name,
                role = if (role != "مشاهد") role else prev.role,
                isOnline = true,
                hasCameraActive = hasCam ?: prev.hasCameraActive,
                isFrontCamera = isFront ?: prev.isFrontCamera,
                isSpeaking = isTalking ?: prev.isSpeaking,
                canChangeVideo = canChangeVideo ?: (prev.canChangeVideo || role.contains("مضيف") || role.contains("مشرف")),
                voiceLevel = voiceLevel ?: prev.voiceLevel,
                avatarUrl = resolvedAvatar.ifBlank { prev.avatarUrl }
            )
        } else {
            roomUsers.add(
                YouTubeRoomUser(
                    id = uId,
                    name = safeName,
                    role = role,
                    isHost = role.contains("مضيف"),
                    isOnline = true,
                    isSpeaking = isTalking ?: false,
                    hasCameraActive = hasCam ?: false,
                    isFrontCamera = isFront ?: true,
                    avatarBg = avatarColor,
                    canChangeVideo = canChangeVideo ?: (role.contains("مضيف") || role.contains("مشرف")),
                    voiceLevel = voiceLevel ?: 0.8f,
                    avatarUrl = resolvedAvatar
                )
            )
        }
    }

    fun exitRoomCleanly() {
        if (isRoomDisposed) return
        isRoomDisposed = true
        remoteProtectedRoomUsers.clear()
        AppSettingsManager.setRemoteRoomProtection(context, false)
        try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
        try { roomMediaRecorder?.release() } catch (_: Throwable) {}
        roomMediaRecorder = null
        MediaStreamPlaybackHolder.releaseRoom(context.applicationContext, roomId)
        if (RoomNavState.activeRoomId == roomId) {
            RoomNavState.clear()
        }
        onBack()
    }

    val syncSocket = remember(roomId) {
        MoviesSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            onMovieChangeReceived = { streamUrl, title, posterUrl ->
                val cleanUrl = streamUrl.trim()
                if (cleanUrl.isBlank()) return@MoviesSyncWebSocket
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = cleanUrl,
                    title = title.ifBlank { "قناة مباشرة" },
                    posterUrl = posterUrl,
                    autoPlay = true,
                    liveHint = true
                )
            },
            onPlaybackStateReceived = { playState, pos ->
                if (!MediaStreamPlaybackHolder.isLiveStream && pos >= 0f && kotlin.math.abs(MediaStreamPlaybackHolder.currentPositionSec - pos) > 1.8f) {
                    MediaStreamPlaybackHolder.seekTo(pos)
                }
                if (playState != MediaStreamPlaybackHolder.isPlaying) {
                    MediaStreamPlaybackHolder.setPlaybackPlaying(context, playState)
                }
            },
            onChatMessageReceived = { incoming ->
                val converted = YouTubeChatMessage(
                    id = if (chatMessages.any { it.id == incoming.id }) "${incoming.id}_${UUID.randomUUID().toString().take(6)}" else incoming.id,
                    sender = incoming.sender,
                    text = when {
                        incoming.text.startsWith("[IMAGE]:") -> "📷 صورة"
                        incoming.text.startsWith("[AUDIO]:") -> "🎤 رسالة صوتية"
                        else -> incoming.text
                    },
                    time = incoming.time,
                    isMe = false,
                    avatarColor = incoming.avatarColor,
                    imageUrl = if (incoming.text.startsWith("[IMAGE]:")) incoming.text.removePrefix("[IMAGE]:") else incoming.imageUrl,
                    audioUrl = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(0) else incoming.audioUrl,
                    audioDurationSec = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(1)?.toIntOrNull() ?: 0 else incoming.audioDurationSec
                )
                chatMessages.add(converted)
                if (activeSubTab != TvRoomSubTab.CHAT) unreadChatCount++
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                    val curLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, voiceLevel = curLevel, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                        client.broadcastVideoAudioShareState(MediaStreamPlaybackHolder.shareVideoAudioEnabled)
                        val activeUrl = MediaStreamPlaybackHolder.currentStreamUrl
                        if (activeUrl.isNotBlank()) {
                            client.broadcastMovieChange(activeUrl, MediaStreamPlaybackHolder.currentMediaTitle, MediaStreamPlaybackHolder.currentPosterUrl)
                        }
                    }
                }
            },
            onMemberActionReceived = { targetId, action ->
                val matchesMe = targetId.equals(currentUserId, ignoreCase = true) ||
                    userAliases.any { it.equals(targetId.trim(), ignoreCase = true) }
                if (matchesMe) {
                    val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                    when (action) {
                        "KICK" -> {
                            Toast.makeText(context, "تم إخراجك من الغرفة بواسطة المشرف", Toast.LENGTH_LONG).show()
                            exitRoomCleanly()
                        }
                        "MUTE_VOICE" -> {
                            isIntercomTalking = false
                            ZegoCallManager.stopPublishingAudio()
                            ZegoCallManager.setMicrophoneMute(true)
                            RealVoipEngine.setMute(true)
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                        }
                        "UNMUTE_VOICE" -> {
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                        }
                        "MUTE_CHAT" -> {
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                        }
                        "UNMUTE_CHAT" -> {
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                        }
                        "ALLOW_VIDEO" -> {
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            Toast.makeText(context, "تم منحك صلاحية تغيير القنوات والتحكم بالبث 🎬", Toast.LENGTH_SHORT).show()
                        }
                        "RESTRICT_VIDEO" -> {
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            Toast.makeText(context, "تم إيقاف صلاحية التحكم بالبث 🔒", Toast.LENGTH_SHORT).show()
                        }
                        "SET_MODERATOR" -> {
                            grantedModerator = true
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            Toast.makeText(context, "تمت ترقيتك لمشرف داخل هذه الغرفة 🛡️", Toast.LENGTH_SHORT).show()
                        }
                        "DEMOTE" -> {
                            grantedModerator = false
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
                            Toast.makeText(context, "تم إلغاء صلاحية الإشراف والتحكم", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    val idx = roomUsers.indexOfFirst { it.id.equals(targetId, ignoreCase = true) }
                    if (idx >= 0) {
                        when (action) {
                            "KICK" -> roomUsers.removeAll { it.id.equals(targetId, ignoreCase = true) }
                            "MUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                            "UNMUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                            "MUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                            "UNMUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                            "ALLOW_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            "RESTRICT_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            "SET_MODERATOR" -> roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            "DEMOTE" -> roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
                        }
                    }
                }
            },
            onVoiceStateReceived = { uId, uName, talking -> upsertRemoteUser(uId, uName, isTalking = talking) },
            onVoiceLevelReceived = { uId, talking, level -> upsertRemoteUser(uId, "مشاهد", isTalking = talking, voiceLevel = level) },
            onCameraStateReceived = { uId, uName, camOn, front -> upsertRemoteUser(uId, uName, hasCam = camOn, isFront = front) },
            onPresenceReceived = { uId, uName, status ->
                if (status == "offline") roomUsers.removeAll { it.id.equals(uId, true) }
                else upsertRemoteUser(uId, uName)
            },
            onMemberHelloReceived = { uId, uName, role, camOn, front, talking -> upsertRemoteUser(uId, uName, role = role, hasCam = camOn, isFront = front, isTalking = talking) },
            onMemberPermissionHelloReceived = { uId, canChange ->
                val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
                if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = canChange || roomUsers[idx].canChangeVideo)
            },
            onMemberAvatarHelloReceived = { uId, avatarUrl -> upsertRemoteUser(uId, "مشاهد", avatarUrl = avatarUrl) },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (preventShot) remoteProtectedRoomUsers[uId] = true else remoteProtectedRoomUsers.remove(uId)
                AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.isNotEmpty())
            },
            onCameraLayoutReceived = { modeStr, _, shapeStr ->
                try { cameraLayoutMode = YouTubeCameraLayoutMode.valueOf(modeStr) } catch (_: Throwable) {}
                try { cameraBoxShape = CameraBoxShape.valueOf(shapeStr) } catch (_: Throwable) {}
            },
            onVideoAudioShareStateReceived = { shared, _ -> MediaStreamPlaybackHolder.applyRemoteVideoAudioShared(shared) },
            onRoomClosed = {
                Toast.makeText(context, "تم إغلاق الغرفة من قبل المشرف", Toast.LENGTH_LONG).show()
                exitRoomCleanly()
            }
        )
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            isCameraActive = true
            hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
        }
    }
    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        if (perms[Manifest.permission.RECORD_AUDIO] == true) {
            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        }
    }
    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || isStealthMode) return@rememberLauncherForActivityResult
        isSendingImage = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) { isSendingImage = false }
                    return@launch
                }
                CloudflareClient.uploadMediaFile(context, bytes, "tv_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                    coroutineScope.launch(Dispatchers.Main) {
                        isSendingImage = false
                        if (ok && !r2Url.isNullOrBlank()) {
                            chatMessages.add(YouTubeChatMessage("t_${System.currentTimeMillis()}", currentUserName, "📷 صورة", "الآن", true, imageUrl = r2Url))
                            syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { isSendingImage = false }
            }
        }
    }

    fun stopAudioNote(send: Boolean) {
        if (!isRecordingAudioNote) return
        val dur = audioRecordSeconds.coerceAtLeast(1)
        isRecordingAudioNote = false
        try { roomMediaRecorder?.stop() } catch (_: Exception) {}
        try { roomMediaRecorder?.release() } catch (_: Exception) {}
        roomMediaRecorder = null
        val outFile = roomAudioFile
        roomAudioFile = null
        if (send && outFile != null && outFile.exists() && outFile.length() > 800L) {
            isSendingAudioNote = true
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = outFile.readBytes()
                    CloudflareClient.uploadMediaFile(context, bytes, "tv_voice_${System.currentTimeMillis()}.m4a", "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(YouTubeChatMessage("tv_${System.currentTimeMillis()}", currentUserName, "🎤 رسالة صوتية", "الآن", true, audioUrl = r2Url, audioDurationSec = dur))
                                syncSocket.broadcastChatMessage("[AUDIO]:$r2Url|$dur")
                            }
                        }
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) { isSendingAudioNote = false }
                } finally { try { outFile.delete() } catch (_: Exception) {} }
            }
        } else {
            try { outFile?.delete() } catch (_: Exception) {}
        }
    }

    fun startAudioNote() {
        if (isRecordingAudioNote || isStealthMode) return
        if (isIntercomTalking) {
            isIntercomTalking = false
            try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
        try {
            val dir = File(context.cacheDir, "room_voice_notes").apply { mkdirs() }
            val outFile = File(dir, "tv_voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96000)
                setAudioSamplingRate(44100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            roomMediaRecorder = rec
            roomAudioFile = outFile
            audioRecordSeconds = 0
            isRecordingAudioNote = true
        } catch (_: Exception) {
            isRecordingAudioNote = false
        }
    }

    val voiceNotePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startAudioNote()
    }

    LaunchedEffect(isRecordingAudioNote) {
        while (isRecordingAudioNote) {
            delay(1000)
            audioRecordSeconds++
            if (audioRecordSeconds >= 120) stopAudioNote(true)
        }
    }

    fun toggleCamera() {
        if (isStealthMode) return
        if (isCameraActive) {
            isCameraActive = false
            ZegoCallManager.stopWatchPartyCamera()
            syncSocket.broadcastCameraState(false, isFrontCamera)
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                isCameraActive = true
                hasJoinedZegoAudio = true
                ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
                syncSocket.broadcastCameraState(true, isFrontCamera)
            } else cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun setTalking(talk: Boolean) {
        if (isStealthMode) { isIntercomTalking = false; return }
        if (talk && roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.isMutedVoice == true) {
            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
            return
        }
        if (talk) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED else true
            if (!hasMic) {
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBt && !hasRequestedBtConnectThisSession) {
                    needed.add(Manifest.permission.BLUETOOTH_CONNECT)
                    hasRequestedBtConnectThisSession = true
                }
                audioPermLauncher.launch(needed.toTypedArray())
                return
            }
            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        } else {
            isIntercomTalking = false
            if (hasJoinedZegoAudio) try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
    }

    var roomPermissionsReady by remember(roomId) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val entryPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        roomPermissionsReady = true
    }
    LaunchedEffect(roomId) {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !hasCam) entryPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
        else roomPermissionsReady = true
    }

    LaunchedEffect(zegoAudioRoomId, roomPermissionsReady) {
        if (!roomPermissionsReady || isRoomDisposed) return@LaunchedEffect
        hasJoinedZegoAudio = true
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

    LaunchedEffect(roomId) {
        delay(150)
        if (!isRoomDisposed) isWebViewMounted = true
        syncSocket.connect()
        TvChannelsRoomManager.getRoomLatest(context.applicationContext, roomId) { latest ->
            if (isRoomDisposed || latest == null) return@getRoomLatest
            if (latest.hostId.isNotBlank()) serverRoomHostId = latest.hostId
            if (latest.hostName.isNotBlank()) serverRoomHostName = latest.hostName
            serverRoomPrivacyMode = latest.privacyMode
            if (latest.streamUrl.isNotBlank() && latest.streamUrl != MediaStreamPlaybackHolder.currentStreamUrl) {
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = latest.streamUrl,
                    title = latest.currentChannelTitle.ifBlank { latest.title },
                    posterUrl = latest.logoUrl,
                    autoPlay = true,
                    liveHint = true
                )
            }
        }
        if (!isStealthMode && !isRoomDisposed) {
            delay(350)
            val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
            syncSocket.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
            syncSocket.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
        }
    }

    DisposableEffect(roomId, zegoAudioRoomId) {
        onDispose {
            textureViewRefHolder.set(null)
            webViewRefHolder.set(null)
            val act = context as? android.app.Activity
            val trulyExitingActivity = act != null && act.isFinishing && !act.isChangingConfigurations
            if (isRoomDisposed || trulyExitingActivity) {
                remoteProtectedRoomUsers.clear()
                AppSettingsManager.setRemoteRoomProtection(context, false)
                try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
                try { roomMediaRecorder?.release() } catch (_: Throwable) {}
                roomMediaRecorder = null
                MediaStreamPlaybackHolder.releaseRoom(context.applicationContext, roomId)
                try { syncSocket.disconnect() } catch (_: Throwable) {}
                try {
                    ZegoCallManager.stopWatchPartyCamera()
                    ZegoCallManager.stopPublishingAudio()
                    ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                    RealVoipEngine.stopVoipSession(context.applicationContext, zegoAudioRoomId)
                } catch (_: Throwable) {}
            }
        }
    }

    fun selectChannel(channel: TvChannelItem) {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "تغيير القناة متاح لصاحب الغرفة أو من يمنحه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        MediaStreamPlaybackHolder.selectAndLoadStream(
            context = context,
            roomId = roomId,
            streamUrl = channel.streamUrl,
            title = channel.title,
            posterUrl = channel.logo,
            autoPlay = true,
            liveHint = true
        )
        TvChannelsRoomManager.updateRoomChannel(context, roomId, channel.streamUrl, channel.title, channel.logo)
        syncSocket.broadcastMovieChange(channel.streamUrl, channel.title, channel.logo)
    }

    BackHandler {
        when {
            isFullscreenPlay -> isFullscreenPlay = false
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            selectedUserId != null -> selectedUserId = null
            activeSubTab != TvRoomSubTab.PLAYER -> activeSubTab = TvRoomSubTab.PLAYER
            else -> isExitConfirmDialogOpen = true
        }
    }

    val isDark = isAppInDarkTheme()
    val roomTokens = appTokens()
    val roomScreenBg = if (roomTokens.isBlueGlass) Color.Transparent else if (isDark) DarkBg else if (AppSettingsManager.bgThemeState.value == "default") Color(0xFFF4F8FD) else getAppScreenBackground()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == TvRoomSubTab.CHAT
        val playerHeight by animateDpAsState(
            targetValue = if (isPlayerExpanded && !isKeyboardOpen) 286.dp else 212.dp,
            animationSpec = tween(220),
            label = "tv_player_height"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(roomScreenBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SharedMediaRoomHeader(roomTitle = roomTitle, isDark = isDark) { isExitConfirmDialogOpen = true }
                Spacer(modifier = Modifier.height(4.dp))

                if (!isFullscreenPlay) {
                    SharedMediaStreamPlayerBox(
                        roomId = roomId,
                        playerHeight = playerHeight,
                        emptyIcon = Icons.Default.LiveTv,
                        emptyTitle = "بانتظار اختيار قناة تلفزيونية",
                        emptySubtitle = if (hasPlaybackPermission) "اختر أي قناة من القائمة بالأسفل لبدء البث المباشر" else "بانتظار قيام صاحب الغرفة باختيار القناة...",
                        loadingLabel = "جاري تجهيز البث التلفزيوني...",
                        hasPlaybackPermission = hasPlaybackPermission,
                        isWebViewMounted = isWebViewMounted,
                        isRoomDisposed = isRoomDisposed,
                        isDark = isDark,
                        webViewRefHolder = webViewRefHolder,
                        textureViewRefHolder = textureViewRefHolder
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(playerHeight)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(34.dp))
                    }
                }

                if (!isCompactChatTyping) {
                    Spacer(modifier = Modifier.height(5.dp))
                    val isLocalVolMuted = MediaStreamPlaybackHolder.userVolume <= 0.01f
                    SharedMediaPortraitQuickBar(
                        isPlaying = isPlaying,
                        isMuted = isLocalVolMuted,
                        isExpanded = isPlayerExpanded,
                        isDark = isDark,
                        onFullscreenClick = { isFullscreenPlay = true },
                        onTogglePlayPause = if (hasPlaybackPermission) ({
                            val next = !isPlaying
                            MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                            syncSocket.broadcastPlaybackState(next, currentPositionSec)
                        }) else null,
                        onToggleMute = {
                            MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                        },
                        onToggleExpand = { isPlayerExpanded = !isPlayerExpanded }
                    )
                }

                val anySpeaking = roomUsers.any { it.isSpeaking } || isIntercomTalking
                val activeCamCount = roomUsers.count { it.hasCameraActive }

                AnimatedVisibility(visible = !isCompactChatTyping) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(7.dp))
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
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.LiveTv, "القنوات", activeSubTab == TvRoomSubTab.PLAYER, isDark = isDark) { activeSubTab = TvRoomSubTab.PLAYER }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.ChatBubbleOutline, "الدردشة", activeSubTab == TvRoomSubTab.CHAT, badgeCount = unreadChatCount, isDark = isDark) { activeSubTab = TvRoomSubTab.CHAT }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.Videocam, "الكاميرات", activeSubTab == TvRoomSubTab.CAMERAS, badgeCount = activeCamCount, isDark = isDark) { activeSubTab = TvRoomSubTab.CAMERAS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.RecordVoiceOver, "الصوت", activeSubTab == TvRoomSubTab.INTERCOM, showLiveDot = anySpeaking, isDark = isDark) { activeSubTab = TvRoomSubTab.INTERCOM }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.PeopleOutline, "الأعضاء", activeSubTab == TvRoomSubTab.USERS, badgeCount = roomUsers.size, isDark = isDark) { activeSubTab = TvRoomSubTab.USERS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.Settings, "الضبط", activeSubTab == TvRoomSubTab.SETTINGS, isDark = isDark) { activeSubTab = TvRoomSubTab.SETTINGS }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        TvRoomSubTab.PLAYER -> {
                            val categories = remember(channelsCatalog.toList()) {
                                listOf("الكل") + channelsCatalog.map { it.category }.filter { it.isNotBlank() }.distinct()
                            }
                            val visibleChannels = remember(channelsCatalog.toList(), searchQuery, selectedCategory) {
                                val q = searchQuery.trim()
                                channelsCatalog.filter { c ->
                                    (selectedCategory == "الكل" || c.category == selectedCategory) &&
                                        (q.isEmpty() || c.title.contains(q, true) || c.name.contains(q, true) || c.category.contains(q, true))
                                }
                            }
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val searchTok = appTokens()
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = searchTok.pillBg,
                                    border = BorderStroke(1.dp, searchTok.border),
                                    shadowElevation = 1.5.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(modifier = Modifier.size(30.dp).background(searchTok.primarySoft, CircleShape), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Search, contentDescription = null, tint = searchTok.primary, modifier = Modifier.size(16.dp))
                                        }
                                        BasicTextField(
                                            value = searchQuery,
                                            onValueChange = { searchQuery = it },
                                            singleLine = true,
                                            textStyle = TextStyle(fontSize = 12.5.sp, fontFamily = TajawalFontFamily, color = searchTok.textPrimary, fontWeight = FontWeight.Medium),
                                            cursorBrush = SolidColor(searchTok.primary),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(onSearch = { loadChannels(searchQuery, selectedCategory) }),
                                            modifier = Modifier.weight(1f),
                                            decorationBox = { inner ->
                                                if (searchQuery.isEmpty()) Text("ابحث عن قناة فضائية أو رياضية...", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = searchTok.textSecondary)
                                                inner()
                                            }
                                        )
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                                Icon(Icons.Default.Close, contentDescription = "مسح", tint = searchTok.textSecondary, modifier = Modifier.size(15.dp))
                                            }
                                        }
                                        Surface(
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                loadChannels(searchQuery, selectedCategory)
                                            },
                                            shape = RoundedCornerShape(50),
                                            color = Color.Transparent,
                                            shadowElevation = 2.dp,
                                            modifier = Modifier.height(33.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .background(Brush.horizontalGradient(listOf(searchTok.primaryLight, searchTok.primaryDark)), RoundedCornerShape(50))
                                                    .padding(horizontal = 14.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("بحث", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                            }
                                        }
                                    }
                                }

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    itemsIndexed(categories) { _, cat ->
                                        val isSel = selectedCategory == cat
                                        Surface(
                                            onClick = { selectedCategory = cat },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isSel) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                            border = BorderStroke(1.dp, if (isSel) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD)))
                                        ) {
                                            Text(cat, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isSel) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)), modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                        }
                                    }
                                }

                                if (isSearchingChannels && visibleChannels.isEmpty()) {
                                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color(0xFF2563EB), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                                    }
                                } else {
                                    LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        itemsIndexed(visibleChannels, key = { idx, item -> "${item.id}_$idx" }) { _, channel ->
                                            val isCurrent = channel.streamUrl == currentStreamUrl
                                            Surface(
                                                onClick = { selectChannel(channel) },
                                                shape = RoundedCornerShape(16.dp),
                                                color = if (isCurrent) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                                                border = BorderStroke(if (isCurrent) 1.5.dp else 1.dp, if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))),
                                                shadowElevation = if (isCurrent) 2.dp else 0.5.dp,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Box(modifier = Modifier.size(width = 76.dp, height = 52.dp).clip(RoundedCornerShape(11.dp)).background(Color.Black)) {
                                                        AsyncImage(model = channel.logo, contentDescription = channel.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color(0xFFDC2626), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)) {
                                                            Text("مباشر", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                                                        }
                                                    }
                                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                        Text(channel.title, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, maxLines = 2, lineHeight = 15.sp, overflow = TextOverflow.Ellipsis, color = if (isCurrent) (if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)))
                                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                            Text(channel.category, fontSize = 10.sp, fontFamily = TajawalFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (isDark) DarkTextSecondary else Color(0xFF64748B), modifier = Modifier.weight(1f, fill = false))
                                                            if (isCurrent) Icon(Icons.Default.Equalizer, contentDescription = "يبث الآن", tint = Color(0xFF2563EB), modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        TvRoomSubTab.CHAT -> {
                            val isChatMuted = isStealthMode || (roomUsers.find { it.id == currentUserId }?.isMutedChat == true)
                            SharedMediaChatPanel(
                                messages = chatMessages,
                                chatListState = chatListState,
                                chatInputText = chatInputText,
                                onChatInputChange = { chatInputText = it },
                                isCompactChatTyping = isCompactChatTyping,
                                isStealthMode = isStealthMode,
                                isChatMuted = isChatMuted,
                                isRecordingAudioNote = isRecordingAudioNote,
                                audioRecordSeconds = audioRecordSeconds,
                                isSendingImage = isSendingImage,
                                isSendingAudioNote = isSendingAudioNote,
                                isIntercomTalking = isIntercomTalking,
                                isDark = isDark,
                                onSendText = { txt ->
                                    chatMessages.add(YouTubeChatMessage("tc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, txt, "الآن", true))
                                    syncSocket.broadcastChatMessage(txt)
                                    chatInputText = ""
                                },
                                onSendEmoji = { emoji ->
                                    chatMessages.add(YouTubeChatMessage("tc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, emoji, "الآن", true))
                                    syncSocket.broadcastChatMessage(emoji)
                                },
                                onPickImage = { imagePickerLauncher.launch("image/*") },
                                onStartAudioNote = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAudioNote()
                                    else voiceNotePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onStopAudioNote = { send -> stopAudioNote(send) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) }
                            )
                        }

                        TvRoomSubTab.CAMERAS -> {
                            val meUser = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) } ?: YouTubeRoomUser(currentUserId, currentUserName, if (isHost) "مضيف الغرفة 👑" else "مشاهد", isHost = isHost, avatarUrl = currentUserAvatar)
                            val camEntries = remember(roomUsers.toList(), isStealthMode) {
                                val list = mutableListOf<YouTubeRoomUser>()
                                if (!isStealthMode) list.add(meUser)
                                list.addAll(roomUsers.filter { !it.id.equals(currentUserId, true) })
                                list.distinctBy { it.id.lowercase() }
                            }
                            SharedMediaCamerasPanel(
                                allCameraEntries = camEntries,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                isCameraActive = isCameraActive,
                                isFrontCamera = isFrontCamera,
                                isIntercomTalking = isIntercomTalking,
                                isMyVoiceModMuted = myMemberRecord?.isMutedVoice == true,
                                cameraBoxShape = cameraBoxShape,
                                cameraLayoutMode = cameraLayoutMode,
                                individuallyExpandedUserId = individuallyExpandedUserId,
                                locallyMutedAudioIds = locallyMutedAudioIds,
                                isCameraSettingsOpen = isCameraSettingsOpen,
                                onToggleCameraSettings = { isCameraSettingsOpen = !isCameraSettingsOpen },
                                onToggleLocalCamera = { toggleCamera() },
                                onFlipLocalCamera = {
                                    isFrontCamera = !isFrontCamera
                                    if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                    syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
                                },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onSelectLayoutMode = { mode ->
                                    cameraLayoutMode = mode
                                    individuallyExpandedUserId = null
                                    syncSocket.broadcastCameraLayout(mode.name, cameraBoxSize.name, cameraBoxShape.name)
                                },
                                onSelectBoxShape = { shape ->
                                    cameraBoxShape = shape
                                    syncSocket.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, shape.name)
                                },
                                onSelectIndividualExpand = { individuallyExpandedUserId = it }
                            )
                        }

                        TvRoomSubTab.INTERCOM -> {
                            SharedMediaIntercomPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                zegoAudioRoomId = zegoAudioRoomId,
                                roomTypeTag = "tv",
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isDark = isDark,
                                isMutedByMod = myMemberRecord?.isMutedVoice == true,
                                isIntercomTalking = isIntercomTalking,
                                isPushToTalkMode = isPushToTalkMode,
                                isIntercomLoudspeaker = isIntercomLoudspeaker,
                                isNoiseSuppressionEnabled = isNoiseSuppressionEnabled,
                                isEchoCancellationEnabled = isEchoCancellationEnabled,
                                isAutoGainControlEnabled = isAutoGainControlEnabled,
                                micSensitivity = micSensitivity,
                                shareVideoAudioEnabled = shareVideoAudioEnabled,
                                onTogglePushToTalk = {
                                    isPushToTalkMode = !isPushToTalkMode
                                    if (isPushToTalkMode && isIntercomTalking) setTalking(false)
                                },
                                onToggleLoudspeaker = { isIntercomLoudspeaker = it },
                                onSetTalkingState = { setTalking(it) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onMicSensitivityChange = { micSensitivity = it },
                                onNoiseSuppressionChange = { isNoiseSuppressionEnabled = it },
                                onEchoCancellationChange = { isEchoCancellationEnabled = it },
                                onAutoGainChange = { isAutoGainControlEnabled = it },
                                onShareVideoAudioChange = { enabled ->
                                    if (!isHost && !isAppOwner) Toast.makeText(context, "متاح لمضيف الغرفة فقط 🔒", Toast.LENGTH_SHORT).show()
                                    else {
                                        val ok = MediaStreamPlaybackHolder.applyShareVideoAudio(enabled)
                                        if (ok) syncSocket.broadcastVideoAudioShareState(enabled)
                                    }
                                }
                            )
                        }

                        TvRoomSubTab.USERS -> {
                            SharedMediaUsersPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                selectedUserId = selectedUserId,
                                onSelectUserId = { selectedUserId = it },
                                onAction = { target, action ->
                                    val idx = roomUsers.indexOfFirst { it.id.equals(target.id, ignoreCase = true) }
                                    when (action) {
                                        "KICK" -> roomUsers.removeAll { it.id.equals(target.id, ignoreCase = true) }
                                        "SET_MODERATOR" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشرف 🛡️", canChangeVideo = true)
                                        "DEMOTE" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشاهد", canChangeVideo = false)
                                        "ALLOW_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = true)
                                        "RESTRICT_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = false)
                                        "MUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = true)
                                        "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = false)
                                        "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = true)
                                        "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = false)
                                    }
                                    syncSocket.broadcastMemberAction(target.id, action)
                                },
                                onGreetUser = { u ->
                                    val msg = "مرحباً يا ${u.name}! 👋"
                                    chatMessages.add(YouTubeChatMessage("tg_${System.currentTimeMillis()}", currentUserName, msg, "الآن", true))
                                    syncSocket.broadcastChatMessage(msg)
                                    selectedUserId = null
                                },
                                onLeaveClick = { isExitConfirmDialogOpen = true },
                                onInviteFriendsClick = {
                                    isLoadingInviteFriends = true
                                    isInviteFriendsDialogOpen = true
                                    CloudflareClient.getFriendsList(context) { loaded ->
                                        friendsForInvite = loaded.filter { !it.isBlocked }
                                        isLoadingInviteFriends = false
                                    }
                                }
                            )
                        }

                        TvRoomSubTab.SETTINGS -> {
                            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                // 1. Room Name & Identity Card
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                                Icon(Icons.Default.LiveTv, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                Text(roomTitle, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                        Text("معرّف الغرفة: $roomId • كود الانضمام: $roomCode", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF64748B))
                                    }
                                }

                                // 2. Live Broadcast Controls
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.LiveTv, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(20.dp))
                                                Text("التحكم في البث التلفزيوني", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                            }
                                            Text(if (MediaStreamPlaybackHolder.isLiveStream) "بث مباشر 🔴" else formatStreamTime(displayPositionSec), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                        }
                                        if (hasPlaybackPermission) {
                                            if (!MediaStreamPlaybackHolder.isLiveStream) {
                                                Slider(
                                                    value = displayPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)),
                                                    onValueChange = { isScrubbingVideoSlider = true; sliderScrubSec = it },
                                                    onValueChangeFinished = { isScrubbingVideoSlider = false; MediaStreamPlaybackHolder.seekTo(sliderScrubSec); syncSocket.broadcastPlaybackState(isPlaying, sliderScrubSec) },
                                                    valueRange = 0f..totalDurationSec.coerceAtLeast(1f),
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = Color(0xFF2563EB),
                                                        activeTrackColor = Color(0xFF2563EB),
                                                        inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                                    )
                                                )
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                                PlaybackControlButton(if (isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (isPlaying) "إيقاف مؤقت" else "تشغيل", if (isPlaying) Color(0xFFDC2626) else Color(0xFF10B981), isLarge = true) {
                                                    val next = !isPlaying
                                                    MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                                                    syncSocket.broadcastPlaybackState(next, currentPositionSec)
                                                }
                                                PlaybackControlButton(Icons.Default.Refresh, "إعادة تحميل البث", Color(0xFF2563EB)) {
                                                    if (currentStreamUrl.isNotBlank()) {
                                                        MediaStreamPlaybackHolder.selectAndLoadStream(context, roomId, currentStreamUrl, MediaStreamPlaybackHolder.currentMediaTitle, forceReload = true)
                                                    }
                                                }
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                                                    Text("التحكم في البث متاح لصاحب الغرفة أو من يمنحه الإذن فقط", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF475569), modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                        SettingsSwitchRow("تكبير شاشة العرض", "توسيع إطار شاشة البث في الأعلى", isPlayerExpanded, isDark) { isPlayerExpanded = it }
                                        SettingsSwitchRow("تشغيل عبر بروكسي السحابة", "تفعيل البروكسي السحابي عند تقطع القناة", MediaStreamPlaybackHolder.useCloudProxy, isDark) {
                                            MediaStreamPlaybackHolder.applyCloudProxyMode(context, it)
                                        }
                                        Column(modifier = Modifier.padding(top = 2.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Icon(
                                                        imageVector = if (videoVolume == 0f) Icons.Default.VolumeOff else if (videoVolume > 0.5f) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                                        contentDescription = null,
                                                        tint = Color(0xFF2563EB),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text("مستوى صوت البث", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                }
                                                Text("${(videoVolume * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                                            }
                                            Slider(
                                                value = videoVolume,
                                                onValueChange = { MediaStreamPlaybackHolder.applyUserVolume(it) },
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
                                                )
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isDark) Color(0xFF052E16) else Color(0xFFF0FDF4),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF14532D) else Color(0xFFBBF7D0)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFF16A34A), modifier = Modifier.size(16.dp))
                                                Text("المزامنة الحقيقية نشطة: أي تغيير في القناة أو التشغيل يطبق فوراً على الجميع.", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D))
                                            }
                                        }
                                    }
                                }

                                // 3. Microphone Sensitivity Bar
                                MicrophoneSensitivitySliderCard(
                                    micSensitivity = micSensitivity,
                                    onSensitivityChange = {
                                        micSensitivity = it
                                        if (isIntercomTalking) syncSocket.broadcastVoiceState(true, ((it - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
                                    },
                                    isDark = isDark
                                )

                                // 4. Exit Room Card
                                SharedMediaExitRoomSettingsCard(
                                    isHost = isHost,
                                    isStealthMode = isStealthMode,
                                    canDeleteRoom = isAppOwner || isHost,
                                    isDark = isDark,
                                    onLeaveClick = { isExitConfirmDialogOpen = true },
                                    onDeleteRoomClick = {
                                        TvChannelsRoomManager.deleteRoom(context, roomId) { ok, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            if (ok) exitRoomCleanly()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isExitConfirmDialogOpen) {
        SharedMediaExitConfirmDialog(onDismiss = { isExitConfirmDialogOpen = false }, onConfirmExit = { isExitConfirmDialogOpen = false; exitRoomCleanly() })
    }

    if (isInviteFriendsDialogOpen) {
        SharedMediaInviteFriendsDialog(
            roomId = roomId,
            roomTitle = roomTitle,
            roomCode = roomCode,
            privacyMode = serverRoomPrivacyMode,
            currentUserId = currentUserId,
            friendsForInvite = friendsForInvite,
            isLoadingInviteFriends = isLoadingInviteFriends,
            invitedFriendIds = invitedFriendIds,
            onDismiss = { isInviteFriendsDialogOpen = false }
        )
    }

    if (isFullscreenPlay) {
        val isLocalVolMuted = MediaStreamPlaybackHolder.userVolume <= 0.01f
        SharedFullscreenLandscapeShell(
            roomUsers = roomUsers,
            chatMessages = chatMessages,
            currentUserId = currentUserId,
            roomTitle = roomTitle,
            isLocalTalking = isIntercomTalking,
            isLocalCameraActive = isCameraActive,
            isFillScreen = isFullscreenFillScreen,
            onToggleFillScreen = {
                val next = !isFullscreenFillScreen
                isFullscreenFillScreen = next
                FullscreenHudPrefs.setFillScreen(context, next)
                MediaStreamPlaybackHolder.setFullscreenFill(next)
            },
            onExitFullscreen = { isFullscreenPlay = false },
            mediaContent = {
                SharedMediaStreamPlayerBox(
                    roomId = roomId,
                    playerHeight = 0.dp,
                    emptyIcon = Icons.Default.LiveTv,
                    emptyTitle = "بانتظار اختيار قناة تلفزيونية",
                    emptySubtitle = "اختر قناة لبدء البث بملء الشاشة",
                    loadingLabel = "جاري تجهيز البث التلفزيوني...",
                    hasPlaybackPermission = hasPlaybackPermission,
                    isWebViewMounted = isWebViewMounted,
                    isRoomDisposed = isRoomDisposed,
                    isDark = true,
                    webViewRefHolder = webViewRefHolder,
                    textureViewRefHolder = textureViewRefHolder,
                    isFullscreen = true
                )
            },
            topBarExtraContent = { onInteract ->
                if (hasPlaybackPermission) {
                    FullscreenIconChip(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل",
                        active = isPlaying,
                        onClick = {
                            onInteract()
                            val next = !isPlaying
                            MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                            syncSocket.broadcastPlaybackState(next, currentPositionSec)
                        }
                    )
                }
                FullscreenIconChip(
                    icon = if (isLocalVolMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    contentDescription = if (isLocalVolMuted) "تشغيل الصوت" else "كتم الصوت",
                    active = isLocalVolMuted,
                    activeColor = Color(0xFFDC2626),
                    onClick = {
                        onInteract()
                        MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                    }
                )
            },
            mediaVolume = MediaStreamPlaybackHolder.userVolume,
            isMediaMuted = isLocalVolMuted,
            onMediaVolumeChange = { vol -> MediaStreamPlaybackHolder.applyUserVolume(vol) },
            onToggleMediaMute = {
                MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
            },
            onToggleMic = { setTalking(!isIntercomTalking) },
            onToggleCamera = { toggleCamera() },
            onSendMessage = { msg ->
                val clean = msg.trim()
                if (clean.isNotEmpty()) {
                    chatMessages.add(YouTubeChatMessage("tc_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(5)}", currentUserName, clean, "الآن", true))
                    syncSocket.broadcastChatMessage(clean)
                }
            },
            canSeek = hasPlaybackPermission && !MediaStreamPlaybackHolder.isLiveStream && totalDurationSec > 1.5f,
            isLiveStream = MediaStreamPlaybackHolder.isLiveStream,
            positionSec = currentPositionSec,
            durationSec = totalDurationSec,
            onSeekTo = { target ->
                val safeTarget = target.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
                MediaStreamPlaybackHolder.seekTo(safeTarget)
                syncSocket.broadcastPlaybackState(isPlaying, safeTarget)
            },
            onSwitchCamera = {
                isFrontCamera = !isFrontCamera
                if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
            },
            canManageMembers = (isHost || isAppOwner) && !isStealthMode,
            onMemberAction = { target, action ->
                val idx = roomUsers.indexOfFirst { it.id.equals(target.id, ignoreCase = true) }
                when (action) {
                    "KICK" -> roomUsers.removeAll { it.id.equals(target.id, ignoreCase = true) }
                    "SET_MODERATOR" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشرف 🛡️", canChangeVideo = true)
                    "DEMOTE" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشاهد", canChangeVideo = false)
                    "ALLOW_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = true)
                    "RESTRICT_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = false)
                    "MUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = true)
                    "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = false)
                    "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = true)
                    "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = false)
                }
                syncSocket.broadcastMemberAction(target.id, action)
            },
            previewThumbnailUrlProvider = { MediaStreamPlaybackHolder.currentPosterUrl },
            onGrabPreviewBitmap = { sec -> MediaStreamPlaybackHolder.grabPreviewFrameAtSec(sec) },
            availableQualities = MediaStreamPlaybackHolder.availableVideoHeights,
            selectedQuality = MediaStreamPlaybackHolder.selectedQualityHeight,
            onSelectQuality = { h -> MediaStreamPlaybackHolder.selectVideoQuality(h) }
        )
    }
}
