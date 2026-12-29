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
import androidx.compose.ui.draw.shadow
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
import com.almahala.netplay.model.FriendItem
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

// ----------------------------------------------------
// 2. MAIN COMPOSABLE: MoviesRoomScreen (YouTube Room Parity)
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoviesRoomScreen(
    roomId: String = "mov_room_default",
    initialStreamUrl: String = "http://maxshowplayer.site:2052/movie/13968296781874/20098269331298/101.mp4",
    roomTitle: String = "سينما الأفلام والمسلسلات",
    roomCode: String = "#MOV-982142",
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
        if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context).ifBlank { "أحمد" }
    }
    val currentUserEmail = remember { UserManager.getCurrentUser(context)?.email.orEmpty() }
    val userAliases = remember(currentUserId, currentUserName, currentUserEmail) {
        listOf(currentUserId, currentUserName, currentUserEmail).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
    val currentUserAvatar = remember(currentUserId, currentUserName) {
        UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, currentUserId, currentUserName)
    }
    val isAppOwner = remember { MoviesRoomManager.isAppOwner(context) }
    var serverRoomHostId by remember(roomId) { mutableStateOf("") }
    var serverRoomHostName by remember(roomId) { mutableStateOf("") }
    var serverRoomPrivacyMode by remember(roomId) {
        val localMatch = MoviesRoomManager.activeRealRooms.find { it.roomId == roomId }
            ?: MoviesRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }
        mutableStateOf(localMatch?.privacyMode ?: RoomPrivacyMode.PUBLIC)
    }
    val isHost = remember(roomId, currentUserId, currentUserName, serverRoomHostId, serverRoomHostName, isStealthMode) {
        if (isStealthMode) false
        else {
            val activeMatch = MoviesRoomManager.activeRealRooms.find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, true))
            } == true
            val localMatch = MoviesRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, true))
            } == true
            isAppOwner ||
                activeMatch ||
                localMatch ||
                (serverRoomHostId.isNotBlank() && serverRoomHostId.equals(currentUserId, true)) ||
                (serverRoomHostName.isNotBlank() && serverRoomHostName.equals(currentUserName, true)) ||
                (currentUserName.isNotBlank() && roomTitle.contains(currentUserName))
        }
    }
    val zegoAudioRoomId = remember(roomId) { roomId.trim().ifBlank { "mov_room_default" } }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }

    // Sub-tab & UI States
    var activeSubTab by remember(roomId) { mutableStateOf(MoviesRoomSubTab.PLAYER) }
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

    // Retained Playback Binding
    LaunchedEffect(roomId, isHost) {
        MediaStreamPlaybackHolder.ensureRoomSession(
            context = context,
            roomId = roomId,
            roomTitle = roomTitle,
            kind = MediaStreamRoomKind.MOVIES,
            isHost = isHost
        )
        if (!MediaStreamPlaybackHolder.isHoldingRoom(roomId, MediaStreamRoomKind.MOVIES) ||
            MediaStreamPlaybackHolder.currentStreamUrl.isBlank()
        ) {
            if (initialStreamUrl.isNotBlank()) {
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = initialStreamUrl,
                    title = roomTitle.ifBlank { "سينما الأفلام والمسلسلات" },
                    autoPlay = true,
                    liveHint = false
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
    var lastRemoteSyncAppliedAt by remember(roomId) { mutableLongStateOf(0L) }

    // Catalog & Search States
    val moviesCatalog = remember {
        mutableStateListOf<MovieItem>().apply { addAll(MoviesSearchEngine.REAL_M3U_CATALOG) }
    }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("الكل") }
    var isSearchingMovies by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isSearchingMovies = true
        try {
            val loaded = MoviesSearchEngine.searchMovies(context, "")
            if (loaded.isNotEmpty()) {
                moviesCatalog.clear()
                moviesCatalog.addAll(loaded)
                if (MediaStreamPlaybackHolder.currentStreamUrl.isBlank() ||
                    MediaStreamPlaybackHolder.currentStreamUrl.contains("get.php", true)
                ) {
                    val first = loaded.first()
                    MediaStreamPlaybackHolder.selectAndLoadStream(
                        context = context,
                        roomId = roomId,
                        streamUrl = first.streamUrl,
                        title = first.title,
                        posterUrl = first.poster,
                        autoPlay = true,
                        liveHint = false
                    )
                }
            }
        } catch (_: Throwable) {}
        isSearchingMovies = false
    }

    // Audio / Voice / Cameras / Chat States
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
                        avatarBg = Color(0xFF2563EB),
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
                text = "مرحباً بك في $roomTitle! الأفلام والمسلسلات متزامنة للجميع ⚡",
                time = "الآن",
                isMe = false,
                avatarColor = Color(0xFF2563EB)
            )
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(activeSubTab) {
        if (activeSubTab == MoviesRoomSubTab.CHAT) unreadChatCount = 0
    }

    LaunchedEffect(chatMessages.size, activeSubTab) {
        if (activeSubTab == MoviesRoomSubTab.CHAT && chatMessages.isNotEmpty()) {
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
        ZegoCallManager.setAudioProcessingOptions(
            ans = isNoiseSuppressionEnabled,
            aec = isEchoCancellationEnabled,
            agc = isAutoGainControlEnabled
        )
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
        val palette = listOf(Color(0xFF2563EB), Color(0xFF7C3AED), Color(0xFF059669), Color(0xFFD97706), Color(0xFFDB2777))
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
                lastRemoteSyncAppliedAt = System.currentTimeMillis()
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = cleanUrl,
                    title = title.ifBlank { "فيلم متزامن" },
                    posterUrl = posterUrl,
                    autoPlay = true,
                    liveHint = false
                )
            },
            onPlaybackStateReceived = { playState, pos ->
                lastRemoteSyncAppliedAt = System.currentTimeMillis()
                if (pos >= 0f && kotlin.math.abs(MediaStreamPlaybackHolder.currentPositionSec - pos) > 1.8f) {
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
                if (activeSubTab != MoviesRoomSubTab.CHAT) unreadChatCount++
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                    val curLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(
                        role = myRole,
                        hasCameraActive = isCameraActive,
                        isFrontCamera = isFrontCamera,
                        isTalking = isIntercomTalking,
                        voiceLevel = curLevel,
                        avatarUrl = currentUserAvatar,
                        canChangeVideo = hasPlaybackPermission
                    )
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                        client.broadcastVideoAudioShareState(MediaStreamPlaybackHolder.shareVideoAudioEnabled)
                        val activeUrl = MediaStreamPlaybackHolder.currentStreamUrl
                        if (activeUrl.isNotBlank()) {
                            client.broadcastMovieChange(
                                streamUrl = activeUrl,
                                title = MediaStreamPlaybackHolder.currentMediaTitle,
                                posterUrl = MediaStreamPlaybackHolder.currentPosterUrl,
                                positionSec = MediaStreamPlaybackHolder.currentPositionSec,
                                isPlaying = MediaStreamPlaybackHolder.isPlaying
                            )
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
                            Toast.makeText(context, "تم منحك صلاحية تغيير الفيلم والتحكم بالبث 🎬", Toast.LENGTH_SHORT).show()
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
            onMemberHelloReceived = { uId, uName, role, camOn, front, talking ->
                upsertRemoteUser(uId, uName, role = role, hasCam = camOn, isFront = front, isTalking = talking)
            },
            onMemberPermissionHelloReceived = { uId, canChange ->
                val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
                if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = canChange || roomUsers[idx].canChangeVideo)
            },
            onMemberAvatarHelloReceived = { uId, avatarUrl ->
                upsertRemoteUser(uId, "مشاهد", avatarUrl = avatarUrl)
            },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (preventShot) remoteProtectedRoomUsers[uId] = true else remoteProtectedRoomUsers.remove(uId)
                AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.isNotEmpty())
            },
            onCameraLayoutReceived = { modeStr, _, shapeStr ->
                try { cameraLayoutMode = YouTubeCameraLayoutMode.valueOf(modeStr) } catch (_: Throwable) {}
                try { cameraBoxShape = CameraBoxShape.valueOf(shapeStr) } catch (_: Throwable) {}
            },
            onVideoAudioShareStateReceived = { shared, _ ->
                MediaStreamPlaybackHolder.applyRemoteVideoAudioShared(shared)
            },
            onRoomClosed = {
                Toast.makeText(context, "تم إغلاق الغرفة من قبل المشرف", Toast.LENGTH_LONG).show()
                exitRoomCleanly()
            }
        )
    }

    // Permission Launchers
    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            isCameraActive = true
            hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
        } else {
            Toast.makeText(context, "يرجى منح إذن الكاميرا 🔒", Toast.LENGTH_SHORT).show()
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
        } else {
            Toast.makeText(context, "يرجى منح إذن الميكروفون للتحدث 🔒", Toast.LENGTH_SHORT).show()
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
                CloudflareClient.uploadMediaFile(context, bytes, "mov_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                    coroutineScope.launch(Dispatchers.Main) {
                        isSendingImage = false
                        if (ok && !r2Url.isNullOrBlank()) {
                            chatMessages.add(YouTubeChatMessage("m_${System.currentTimeMillis()}", currentUserName, "📷 صورة", "الآن", true, imageUrl = r2Url))
                            syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                        } else Toast.makeText(context, "تعذر رفع الصورة", Toast.LENGTH_SHORT).show()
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
                    CloudflareClient.uploadMediaFile(context, bytes, "mov_voice_${System.currentTimeMillis()}.m4a", "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(YouTubeChatMessage("mv_${System.currentTimeMillis()}", currentUserName, "🎤 رسالة صوتية", "الآن", true, audioUrl = r2Url, audioDurationSec = dur))
                                syncSocket.broadcastChatMessage("[AUDIO]:$r2Url|$dur")
                            } else Toast.makeText(context, "تعذر رفع البصمة الصوتية", Toast.LENGTH_SHORT).show()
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
            val outFile = File(dir, "mov_voice_${System.currentTimeMillis()}.m4a")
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
            Toast.makeText(context, "تعذر تشغيل الميكروفون للتسجيل", Toast.LENGTH_SHORT).show()
        }
    }

    val voiceNotePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startAudioNote()
        else Toast.makeText(context, "يرجى منح إذن الميكروفون لتسجيل البصمة 🔒", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(isRecordingAudioNote) {
        while (isRecordingAudioNote) {
            delay(1000)
            audioRecordSeconds++
            if (audioRecordSeconds >= 120) stopAudioNote(true)
        }
    }

    fun toggleCamera() {
        if (isStealthMode) {
            Toast.makeText(context, "وضع التخفي مفعّل: تشاهد بصمت 👻", Toast.LENGTH_SHORT).show()
            return
        }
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
            } else {
                cameraPermLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun setTalking(talk: Boolean) {
        if (isStealthMode) {
            isIntercomTalking = false
            Toast.makeText(context, "وضع التخفي مفعّل 👻", Toast.LENGTH_SHORT).show()
            return
        }
        if (talk && roomUsers.find { it.id == currentUserId }?.isMutedVoice == true) {
            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
            return
        }
        if (talk) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else true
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
                roomType = "movies"
            )
        } catch (_: Throwable) {}
    }

    LaunchedEffect(roomId) {
        delay(150)
        if (!isRoomDisposed) isWebViewMounted = true
        syncSocket.connect()
        MoviesRoomManager.getRoomLatest(context.applicationContext, roomId) { latest ->
            if (isRoomDisposed || latest == null) return@getRoomLatest
            if (latest.hostId.isNotBlank()) serverRoomHostId = latest.hostId
            if (latest.hostName.isNotBlank()) serverRoomHostName = latest.hostName
            serverRoomPrivacyMode = latest.privacyMode
            if (latest.streamUrl.isNotBlank() && latest.streamUrl != MediaStreamPlaybackHolder.currentStreamUrl) {
                lastRemoteSyncAppliedAt = System.currentTimeMillis()
                MediaStreamPlaybackHolder.selectAndLoadStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = latest.streamUrl,
                    title = latest.currentMovieTitle.ifBlank { latest.title },
                    posterUrl = latest.posterUrl,
                    autoPlay = true,
                    liveHint = false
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

    LaunchedEffect(isPlaying, isHost, isStealthMode) {
        if (isHost && !isStealthMode && isPlaying) {
            while (true) {
                delay(5000)
                if (MediaStreamPlaybackHolder.isPlaying && !isRoomDisposed &&
                    (MediaStreamPlaybackHolder.isMediaPrepared || MediaStreamPlaybackHolder.useWebViewFallback)
                ) {
                    syncSocket.broadcastPlaybackState(true, MediaStreamPlaybackHolder.currentPositionSec)
                }
            }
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

    fun selectMovie(movie: MovieItem) {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "تغيير الفيلم متاح لصاحب الغرفة أو من يمنحه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        MediaStreamPlaybackHolder.selectAndLoadStream(
            context = context,
            roomId = roomId,
            streamUrl = movie.streamUrl,
            title = movie.title,
            posterUrl = movie.poster,
            autoPlay = true,
            liveHint = false
        )
        MoviesRoomManager.updateRoomMovie(context, roomId, movie.streamUrl, movie.title, movie.poster)
        syncSocket.broadcastMovieChange(movie.streamUrl, movie.title, movie.poster, 0f, true)
    }

    fun performSeek(targetSec: Float) {
        if (!hasPlaybackPermission) return
        val safeSec = targetSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
        MediaStreamPlaybackHolder.seekTo(safeSec)
        syncSocket.broadcastPlaybackState(isPlaying, safeSec)
    }

    fun togglePlayback() {
        if (!hasPlaybackPermission) return
        val next = !isPlaying
        MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
        syncSocket.broadcastPlaybackState(next, currentPositionSec)
    }

    BackHandler {
        when {
            isFullscreenPlay -> isFullscreenPlay = false
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            selectedUserId != null -> selectedUserId = null
            activeSubTab != MoviesRoomSubTab.PLAYER -> activeSubTab = MoviesRoomSubTab.PLAYER
            else -> isExitConfirmDialogOpen = true
        }
    }

    val isDark = isAppInDarkTheme()
    val roomTokens = appTokens()
    val roomScreenBg = if (roomTokens.isBlueGlass) Color.Transparent else if (isDark) DarkBg else if (AppSettingsManager.bgThemeState.value == "default") Color(0xFFF4F8FD) else getAppScreenBackground()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == MoviesRoomSubTab.CHAT
        val playerHeight by animateDpAsState(
            targetValue = if (isPlayerExpanded && !isKeyboardOpen) 286.dp else 212.dp,
            animationSpec = tween(220),
            label = "mov_player_height"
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
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SharedMediaRoomHeader(roomTitle = roomTitle, isDark = isDark) { isExitConfirmDialogOpen = true }
                Spacer(modifier = Modifier.height(4.dp))

                if (!isFullscreenPlay) {
                    SharedMediaStreamPlayerBox(
                        roomId = roomId,
                        playerHeight = playerHeight,
                        emptyIcon = Icons.Default.Movie,
                        emptyTitle = "بانتظار اختيار فيلم أو مسلسل",
                        emptySubtitle = if (hasPlaybackPermission) "اختر أي فيلم من القائمة بالأسفل لبدء المشاهدة المتزامنة" else "بانتظار قيام صاحب الغرفة باختيار الفيلم...",
                        loadingLabel = "جاري تجهيز بث الفيلم...",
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
                        onTogglePlayPause = if (hasPlaybackPermission) ({ togglePlayback() }) else null,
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
                                    YouTubeDockIconButton(Icons.Default.Movie, "الأفلام", activeSubTab == MoviesRoomSubTab.PLAYER, isDark = isDark) { activeSubTab = MoviesRoomSubTab.PLAYER }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.ChatBubbleOutline, "الدردشة", activeSubTab == MoviesRoomSubTab.CHAT, badgeCount = unreadChatCount, isDark = isDark) { activeSubTab = MoviesRoomSubTab.CHAT }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.Videocam, "الكاميرات", activeSubTab == MoviesRoomSubTab.CAMERAS, badgeCount = activeCamCount, isDark = isDark) { activeSubTab = MoviesRoomSubTab.CAMERAS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.RecordVoiceOver, "الصوت", activeSubTab == MoviesRoomSubTab.INTERCOM, showLiveDot = anySpeaking, isDark = isDark) { activeSubTab = MoviesRoomSubTab.INTERCOM }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.PeopleOutline, "الأعضاء", activeSubTab == MoviesRoomSubTab.USERS, badgeCount = roomUsers.size, isDark = isDark) { activeSubTab = MoviesRoomSubTab.USERS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(Icons.Default.Settings, "الضبط", activeSubTab == MoviesRoomSubTab.SETTINGS, isDark = isDark) { activeSubTab = MoviesRoomSubTab.SETTINGS }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        MoviesRoomSubTab.PLAYER -> {
                            val categories = remember(moviesCatalog.toList()) {
                                listOf("الكل") + moviesCatalog.map { it.category }.filter { it.isNotBlank() }.distinct()
                            }
                            val visibleMovies = remember(moviesCatalog.toList(), searchQuery, selectedCategory) {
                                val q = searchQuery.trim()
                                moviesCatalog.filter { m ->
                                    (selectedCategory == "الكل" || m.category == selectedCategory) &&
                                        (q.isEmpty() || m.title.contains(q, true) || m.name.contains(q, true) || m.category.contains(q, true))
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
                                            keyboardActions = KeyboardActions(onSearch = {
                                                coroutineScope.launch {
                                                    isSearchingMovies = true
                                                    val res = MoviesSearchEngine.searchMovies(context, searchQuery)
                                                    if (res.isNotEmpty()) { moviesCatalog.clear(); moviesCatalog.addAll(res) }
                                                    isSearchingMovies = false
                                                }
                                            }),
                                            modifier = Modifier.weight(1f),
                                            decorationBox = { inner ->
                                                if (searchQuery.isEmpty()) Text("ابحث عن أي فيلم أو مسلسل...", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = searchTok.textSecondary)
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
                                                coroutineScope.launch {
                                                    isSearchingMovies = true
                                                    val res = MoviesSearchEngine.searchMovies(context, searchQuery)
                                                    if (res.isNotEmpty()) { moviesCatalog.clear(); moviesCatalog.addAll(res) }
                                                    isSearchingMovies = false
                                                }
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

                                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

                                if (isSearchingMovies && visibleMovies.isEmpty()) {
                                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color(0xFF2563EB), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                                    }
                                } else {
                                    LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        itemsIndexed(visibleMovies, key = { idx, item -> "${item.id}_$idx" }) { _, movie ->
                                            val isCurrent = movie.streamUrl == currentStreamUrl
                                            Surface(
                                                onClick = { selectMovie(movie) },
                                                shape = RoundedCornerShape(16.dp),
                                                color = if (isCurrent) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                                                border = BorderStroke(if (isCurrent) 1.5.dp else 1.dp, if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))),
                                                shadowElevation = if (isCurrent) 2.dp else 0.5.dp,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Box(modifier = Modifier.size(width = 96.dp, height = 58.dp).clip(RoundedCornerShape(11.dp)).background(Color.Black)) {
                                                        AsyncImage(model = movie.poster, contentDescription = movie.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                        if (movie.duration.isNotBlank()) {
                                                            Box(modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                                                                Text(movie.duration, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Color.White, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                                                            }
                                                        }
                                                    }
                                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                        Text(movie.title, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, maxLines = 2, lineHeight = 15.sp, overflow = TextOverflow.Ellipsis, color = if (isCurrent) (if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)))
                                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                            Text(movie.category, fontSize = 10.sp, fontFamily = TajawalFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (isDark) DarkTextSecondary else Color(0xFF64748B), modifier = Modifier.weight(1f, fill = false))
                                                            if (isCurrent) Icon(Icons.Default.Equalizer, contentDescription = "مشغل الآن", tint = Color(0xFF2563EB), modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        MoviesRoomSubTab.CHAT -> {
                            val isChatMuted = isStealthMode || (roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.isMutedChat == true)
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
                                    chatMessages.add(YouTubeChatMessage("mc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, txt, "الآن", true))
                                    syncSocket.broadcastChatMessage(txt)
                                    chatInputText = ""
                                },
                                onSendEmoji = { emoji ->
                                    chatMessages.add(YouTubeChatMessage("mc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, emoji, "الآن", true))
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

                        MoviesRoomSubTab.CAMERAS -> {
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

                        MoviesRoomSubTab.INTERCOM -> {
                            SharedMediaIntercomPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                zegoAudioRoomId = zegoAudioRoomId,
                                roomTypeTag = "movies",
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
                                        else Toast.makeText(context, "اختر فيلماً مباشراً أولاً لتفعيل بث صوته", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }

                        MoviesRoomSubTab.USERS -> {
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
                                    chatMessages.add(YouTubeChatMessage("mg_${System.currentTimeMillis()}", currentUserName, msg, "الآن", true))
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

                        MoviesRoomSubTab.SETTINGS -> {
                            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                // 1. Room Name & Identity Card
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                                Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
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

                                // 2. Playback & Seek Controls
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.FastForward, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                Text("التحكم في تشغيل وتقديم الفيلم", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                            }
                                            Text("${formatStreamTime(displayPositionSec)} / ${formatStreamTime(totalDurationSec)}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                                        }
                                        if (hasPlaybackPermission) {
                                            Slider(
                                                value = displayPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)),
                                                onValueChange = { isScrubbingVideoSlider = true; sliderScrubSec = it },
                                                onValueChangeFinished = { isScrubbingVideoSlider = false; performSeek(sliderScrubSec) },
                                                valueRange = 0f..totalDurationSec.coerceAtLeast(1f),
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                                )
                                            )
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                                PlaybackControlButton(Icons.Default.Replay10, "-10 ثوانٍ", if (isDark) DarkTextPrimary else Color(0xFF475569)) { performSeek(displayPositionSec - 10f) }
                                                PlaybackControlButton(if (isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (isPlaying) "إيقاف مؤقت" else "تشغيل", if (isPlaying) Color(0xFFDC2626) else Color(0xFF10B981), isLarge = true) { togglePlayback() }
                                                PlaybackControlButton(Icons.Default.Forward10, "+10 ثوانٍ", if (isDark) DarkTextPrimary else Color(0xFF475569)) { performSeek(displayPositionSec + 10f) }
                                                PlaybackControlButton(Icons.Default.Replay, "من البداية", Color(0xFF2563EB)) { performSeek(0f) }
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
                                                    Text("شريط التقديم والإيقاف متاح لصاحب الغرفة أو من يمنحه الإذن فقط", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF475569), modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                        SettingsSwitchRow("تكبير شاشة العرض", "توسيع إطار مشغل الفيلم في الأعلى", isPlayerExpanded, isDark) { isPlayerExpanded = it }
                                        SettingsSwitchRow("تشغيل عبر بروكسي السحابة", "تفعيل البروكسي السحابي عند تعذر البث المباشر", MediaStreamPlaybackHolder.useCloudProxy, isDark) {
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
                                                    Text("مستوى صوت الفيلم", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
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
                                                Text("المزامنة الحقيقية نشطة: أي تقديم أو تأخير أو إيقاف يطبق فوراً على جميع المتواجدين.", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D))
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
                                        MoviesRoomManager.deleteRoomAsHostOrOwner(context, roomId) { ok, msg ->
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
                    emptyIcon = Icons.Default.Movie,
                    emptyTitle = "بانتظار اختيار فيلم أو مسلسل",
                    emptySubtitle = "اختر فيلماً لبدء العرض بملء الشاشة",
                    loadingLabel = "جاري تجهيز بث الفيلم...",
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
                            togglePlayback()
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
                    chatMessages.add(YouTubeChatMessage("mc_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(5)}", currentUserName, clean, "الآن", true))
                    syncSocket.broadcastChatMessage(clean)
                }
            },
            canSeek = hasPlaybackPermission && !MediaStreamPlaybackHolder.isLiveStream && totalDurationSec > 1.5f,
            isLiveStream = MediaStreamPlaybackHolder.isLiveStream,
            positionSec = currentPositionSec,
            durationSec = totalDurationSec,
            onSeekTo = { target -> performSeek(target) },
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
            searchQuery = searchQuery,
            onSearchQueryChange = if (hasPlaybackPermission) ({ q -> searchQuery = q }) else null,
            onSearchSubmit = if (hasPlaybackPermission) ({ q ->
                coroutineScope.launch {
                    isSearchingMovies = true
                    try {
                        val res = MoviesSearchEngine.searchMovies(context, q)
                        if (res.isNotEmpty()) {
                            moviesCatalog.clear()
                            moviesCatalog.addAll(res)
                        }
                    } catch (_: Throwable) {}
                    isSearchingMovies = false
                }
            }) else null,
            searchPlaceholder = "بحث فيلم أو مسلسل...",
            searchResults = remember(moviesCatalog.toList(), searchQuery, currentStreamUrl) {
                val q = searchQuery.trim()
                val filtered = if (q.isEmpty()) moviesCatalog.toList() else moviesCatalog.filter {
                    it.title.contains(q, true) || it.category.contains(q, true)
                }
                filtered.distinctBy { it.streamUrl }.take(30).mapIndexed { idx, m ->
                    FullscreenSearchResultItem(
                        id = "${m.id}_$idx",
                        title = m.title,
                        subtitle = m.category,
                        badge = m.duration,
                        thumbnailUrl = m.poster,
                        isCurrent = m.streamUrl == currentStreamUrl
                    )
                }
            },
            isSearching = isSearchingMovies,
            onSelectSearchResult = { item ->
                val target = moviesCatalog.firstOrNull { item.title == it.title && item.subtitle == it.category }
                    ?: moviesCatalog.firstOrNull { it.title == item.title }
                if (target != null) {
                    selectMovie(target)
                }
            },
            previewThumbnailUrlProvider = { MediaStreamPlaybackHolder.currentPosterUrl },
            onGrabPreviewBitmap = { sec -> MediaStreamPlaybackHolder.grabPreviewFrameAtSec(sec) },
            availableQualities = MediaStreamPlaybackHolder.availableVideoHeights,
            selectedQuality = MediaStreamPlaybackHolder.selectedQualityHeight,
            onSelectQuality = { h -> MediaStreamPlaybackHolder.selectVideoQuality(h) }
        )
    }
}
