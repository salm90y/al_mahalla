package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.model.FriendItem
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ----------------------------------------------------
// 1. DATA MODELS & ENUMS FOR YOUTUBE WATCH-PARTY ROOM
// ----------------------------------------------------
enum class YouTubeRoomSubTab {
    PLAYER,
    CHAT,
    CAMERAS,
    INTERCOM,
    USERS,
    SETTINGS
}

enum class CameraBoxSize(val sizeDp: androidx.compose.ui.unit.Dp, val label: String) {
    SMALL(92.dp, "صغير"),
    MEDIUM(130.dp, "متوسط"),
    LARGE(170.dp, "كبير")
}

enum class CameraBoxShape(val label: String) {
    ROUNDED("مستدير"),
    SQUARE("مربع"),
    CIRCLE("دائري")
}

enum class YouTubeCameraLayoutMode(val label: String) {
    ONE_LARGE_REST_SMALL("كاميرا كبيرة والبقية صغار"),
    TWO_LARGE_REST_SMALL("كاميرتان كبار والبقية صغار"),
    ALL_LARGE("كل الكاميرات كبار"),
    ALL_SMALL("كل الكاميرات صغار")
}

data class YouTubeVideoItem(
    val id: String,
    val title: String,
    val channelTitle: String = "يوتيوب",
    val duration: String = "مباشر",
    val viewCount: String = "متزامن",
    val publishedTime: String = "الآن",
    val thumbnailUrl: String = "",
    val category: String = "يوتيوب",
    val isLive: Boolean = false,
    val is4K: Boolean = true
)

data class YouTubeChatMessage(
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

data class YouTubeRoomUser(
    val id: String,
    val name: String,
    var role: String,
    val isHost: Boolean = false,
    val isOnline: Boolean = true,
    val isSpeaking: Boolean = false,
    val hasCameraActive: Boolean = false,
    val isFrontCamera: Boolean = true,
    val avatarBg: Color = Color(0xFF2563EB),
    val canChangeVideo: Boolean = false,
    val isMutedVoice: Boolean = false,
    val isMutedChat: Boolean = false,
    val voiceLevel: Float = 0.8f,
    val avatarUrl: String = ""
)

// Initial library (empty by default until host searches)
val INITIAL_YOUTUBE_CATALOG: List<YouTubeVideoItem> = emptyList()

internal fun formatTime(seconds: Float): String {
    val totalSec = seconds.toInt().coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format("%02d:%02d", mins, secs)
}

// ----------------------------------------------------
// 2. MAIN COMPOSABLE: YouTubeRoomScreen
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeRoomScreen(
    roomId: String = "yt_room_default",
    initialVideoId: String = "",
    roomTitle: String = "سينما اليوتيوب",
    roomCode: String = "#YT-9024",
    isStealthMode: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    AppSettingsManager.EnforceRoomScreenshotProtection()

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
    val currentUserAvatar = remember(currentUserId, currentUserName) {
        com.almahala.netplay.UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, currentUserId, currentUserName)
    }
    val isAppOwner = remember { YouTubeRoomManager.isAppOwner(context) }
    val initialMatchedRoom = remember(roomId) {
        YouTubeRoomManager.getActiveRoomsSnapshot().find { it.roomId == roomId }
            ?: YouTubeRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }
    }
    var serverRoomHostId by remember(roomId) { mutableStateOf(initialMatchedRoom?.hostId.orEmpty()) }
    var serverRoomHostName by remember(roomId) { mutableStateOf(initialMatchedRoom?.hostName.orEmpty()) }
    var serverRoomPrivacyMode by remember(roomId) {
        mutableStateOf(initialMatchedRoom?.privacyMode ?: RoomPrivacyMode.PUBLIC)
    }
    val isHost = remember(roomId, currentUserId, currentUserName, serverRoomHostId, serverRoomHostName, isStealthMode) {
        if (isStealthMode) {
            false
        } else {
            val inMemoryMatch = YouTubeRoomManager.getActiveRoomsSnapshot().find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, ignoreCase = true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, ignoreCase = true))
            } == true
            val localMatch = YouTubeRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }?.let {
                it.hostId.equals(currentUserId, ignoreCase = true) || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, ignoreCase = true))
            } == true
            val serverMatch = (serverRoomHostId.isNotBlank() && serverRoomHostId.equals(currentUserId, ignoreCase = true)) ||
                (serverRoomHostName.isNotBlank() && serverRoomHostName.equals(currentUserName, ignoreCase = true))
            inMemoryMatch || localMatch || serverMatch
        }
    }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }
    val myRoomScreenshotPref = AppSettingsManager.isRoomScreenshotBlockState.value

    // Sub-tab selection (PLAYER default)
    var activeSubTab by remember(roomId) { mutableStateOf<YouTubeRoomSubTab>(YouTubeRoomSubTab.PLAYER) }
    var unreadChatCount by remember(roomId) { mutableIntStateOf(0) }
    var isSyncConnected by remember(roomId) { mutableStateOf(false) }
    var isPlayerExpanded by remember(roomId) { mutableStateOf(false) }
    var isFullscreenPlay by remember(roomId) { mutableStateOf(false) }
    var isFullscreenFillScreen by remember(roomId) { mutableStateOf(FullscreenHudPrefs.fillScreen(context)) }
    LaunchedEffect(isFullscreenPlay, isFullscreenFillScreen) {
        YouTubeRoomPlaybackHolder.setFullscreenFill(if (isFullscreenPlay) isFullscreenFillScreen else true)
    }
    DisposableEffect(Unit) {
        onDispose { YouTubeRoomPlaybackHolder.setFullscreenFill(true) }
    }
    var isSendingImage by remember { mutableStateOf(false) }
    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(activeSubTab) {
        if (activeSubTab == YouTubeRoomSubTab.CHAT) {
            unreadChatCount = 0
        }
    }

    // Video Catalog state (starts empty until user searches)
    val videoCatalog = remember(roomId) {
        mutableStateListOf<YouTubeVideoItem>()
    }

    // Playback and Synchronization States (Retained across background/foreground & rotation via YouTubeRoomPlaybackHolder)
    LaunchedEffect(roomId, roomTitle, isHost) {
        YouTubeRoomPlaybackHolder.ensureRoomSession(context, roomId, roomTitle, isHost)
    }

    val currentVideo = YouTubeRoomPlaybackHolder.currentVideo
    val isPlaying = YouTubeRoomPlaybackHolder.isPlaying
    val videoVolume = YouTubeRoomPlaybackHolder.userVolume
    val currentPositionSec = YouTubeRoomPlaybackHolder.currentPositionSec
    val totalDurationSec = YouTubeRoomPlaybackHolder.totalDurationSec
    val resolvedDirectStream = YouTubeRoomPlaybackHolder.resolvedDirectStream
    val isResolvingStream = YouTubeRoomPlaybackHolder.isResolvingStream
    val useWebViewFallback = YouTubeRoomPlaybackHolder.useWebViewFallback
    val isMediaPrepared = YouTubeRoomPlaybackHolder.isMediaPrepared
    val webViewCrashFallback = YouTubeRoomPlaybackHolder.webViewCrashFallback
    val shareVideoAudioEnabled = YouTubeRoomPlaybackHolder.shareVideoAudioEnabled
    val isRemoteVideoAudioShared = YouTubeRoomPlaybackHolder.isRemoteVideoAudioShared

    var isScrubbingVideoSlider by remember { mutableStateOf(false) }
    var sliderScrubSec by remember { mutableFloatStateOf(0f) }
    val displayPositionSec = if (isScrubbingVideoSlider) sliderScrubSec else currentPositionSec

    var lastVolumeBeforeMute by remember { mutableFloatStateOf(1.0f) }
    val webViewRefHolder = remember { java.util.concurrent.atomic.AtomicReference<WebView?>(null) }
    val textureViewRefHolder = remember { java.util.concurrent.atomic.AtomicReference<TextureView?>(null) }
    var isWebViewInteractive by remember(roomId) { mutableStateOf(false) }
    var isRoomDisposed by remember(roomId) { mutableStateOf(false) }
    var isWebViewMounted by remember(roomId) { mutableStateOf(false) }
    var hasJoinedZegoAudio by remember(roomId) { mutableStateOf(false) }
    var lastRemoteSyncAppliedAt by remember(roomId) { mutableLongStateOf(0L) }
    var lastStateReplyAtMs by remember(roomId) { mutableLongStateOf(0L) }
    var lastWebViewAutoEnforceAtMs by remember(roomId) { mutableLongStateOf(0L) }
    var webViewRecoveryAttempts by remember(roomId) { mutableIntStateOf(0) }
    var hasWebViewPlayedForCurrentVideo by remember(roomId) { mutableStateOf(false) }
    var serverClockOffsetMs by remember(roomId) { mutableLongStateOf(0L) }
    var halfRttLatencyMs by remember(roomId) { mutableLongStateOf(0L) }
    var hasCalibratedClock by remember(roomId) { mutableStateOf(false) }
    var lastAppliedSyncSeq by remember(roomId) { mutableLongStateOf(0L) }
    var hasReceivedMasterState by remember(roomId) { mutableStateOf(false) }
    var masterVideoId by remember(roomId) { mutableStateOf("") }
    var masterPositionSec by remember(roomId) { mutableFloatStateOf(0f) }
    var masterUpdatedAtServerMs by remember(roomId) { mutableLongStateOf(0L) }
    var masterIsPlaying by remember(roomId) { mutableStateOf(false) }
    var masterPlaybackRate by remember(roomId) { mutableFloatStateOf(1f) }

    fun computeExpectedMasterTime(): Float {
        if (!hasReceivedMasterState) return YouTubeRoomPlaybackHolder.currentPositionSec
        if (!masterIsPlaying || masterPlaybackRate <= 0f || masterUpdatedAtServerMs <= 0L) {
            return masterPositionSec.coerceAtLeast(0f)
        }
        val nowServerTimeMs = System.currentTimeMillis() + serverClockOffsetMs
        val elapsedSec = ((nowServerTimeMs - masterUpdatedAtServerMs).coerceAtLeast(0L) / 1000f)
        val transitCompSec = (halfRttLatencyMs.coerceIn(0L, 1000L) / 1000f)
        return (masterPositionSec + (elapsedSec + transitCompSec) * masterPlaybackRate).coerceAtLeast(0f)
    }

    LaunchedEffect(roomId, currentVideo.id) {
        hasWebViewPlayedForCurrentVideo = false
        webViewRecoveryAttempts = 0
    }
    LaunchedEffect(roomId, isPlaying) {
        webViewRecoveryAttempts = 0
    }

    fun updateTextureAspectRatio(tv: TextureView, videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val viewWidth = tv.width.toFloat()
        val viewHeight = tv.height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f) return
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewWidth / viewHeight
        val scaleX: Float
        val scaleY: Float
        if (videoAspect > viewAspect) {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        } else {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        tv.setTransform(matrix)
    }

    fun safeEvaluateJs(js: String) {
        if (isRoomDisposed) return
        YouTubeRoomPlaybackHolder.evaluateJsInRetainedWebView(js)
    }

    // Load initialVideoId once only if PlaybackHolder doesn't already hold an active video for this room.
    // Zero-Impact Join: guests (!isHost) pre-load paused and never auto-play or emit state until Admin state arrives.
    LaunchedEffect(roomId, initialVideoId) {
        val cleanInitId = initialVideoId.trim()
        if (cleanInitId.isNotEmpty() && !YouTubeRoomPlaybackHolder.currentVideo.id.equals(cleanInitId, ignoreCase = false)) {
            if (YouTubeRoomPlaybackHolder.currentVideo.id.isBlank() && !hasReceivedMasterState) {
                val initItem = videoCatalog.find { it.id == cleanInitId } ?: YouTubeVideoItem(
                    id = cleanInitId,
                    title = roomTitle.ifBlank { "فيديو يوتيوب متزامن" },
                    channelTitle = "سحابة Cloudflare",
                    duration = "مباشر",
                    viewCount = "متزامن",
                    publishedTime = "الآن",
                    thumbnailUrl = "https://img.youtube.com/vi/$cleanInitId/hqdefault.jpg"
                )
                YouTubeRoomPlaybackHolder.selectAndLoadVideo(
                    context = context,
                    roomId = roomId,
                    video = initItem,
                    autoPlay = isHost,
                    seekSec = 0f,
                    fromRemoteSync = !isHost
                )
            }
        }
    }

    // Search Bar & Exit Dialog States
    var searchQuery by remember(roomId) { mutableStateOf("") }
    var isDropdownOpen by remember(roomId) { mutableStateOf(false) }
    var isSearchModalOpen by remember(roomId) { mutableStateOf(false) }
    var isSearchingRealYouTube by remember(roomId) { mutableStateOf(false) }
    val liveSearchSuggestions = remember(roomId) { mutableStateListOf<String>() }
    val realSearchResults = remember(roomId) { mutableStateListOf<YouTubeVideoItem>() }
    var isExitConfirmDialogOpen by remember(roomId) { mutableStateOf(false) }

    // Walkie-Talkie Intercom State (Real Zego Engine + Loudspeaker)
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }
    var hasRequestedBtConnectThisSession by remember { mutableStateOf(false) }

    // Cameras Configuration & State
    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf<CameraBoxSize>(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf<CameraBoxShape>(CameraBoxShape.ROUNDED) }
    var cameraLayoutMode by remember { mutableStateOf<YouTubeCameraLayoutMode>(YouTubeCameraLayoutMode.ALL_SMALL) }
    var isCameraSettingsDialogOpen by remember { mutableStateOf(false) }
    var individuallyExpandedUserId by remember(roomId) { mutableStateOf<String?>(null) }
    val locallyMutedAudioIds = remember { mutableStateMapOf<String, Boolean>() }

    // Dialog & Permission States
    var selectedUserForPermissions by remember(roomId) { mutableStateOf<YouTubeRoomUser?>(null) }
    var isInviteFriendsDialogOpen by remember(roomId) { mutableStateOf(false) }
    var friendsForInvite by remember { mutableStateOf<List<FriendItem>>(CloudflareClient.getLocalFriends(context).filter { !it.isBlocked }) }
    var isLoadingInviteFriends by remember { mutableStateOf(false) }
    var inviteSearchQuery by remember(roomId) { mutableStateOf("") }
    val invitedFriendIds = remember(roomId) { mutableStateListOf<String>() }
    var sendingInviteFriendId by remember { mutableStateOf<String?>(null) }

    // Room Participants state (Real authentic users only, strictly scoped per roomId)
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

    val myMemberRecord = roomUsers.find { it.id == currentUserId }
    val isRoomModerator = !isStealthMode && (myMemberRecord?.role?.contains("مشرف") == true)
    val hasPlaybackPermission = !isStealthMode && (isHost || isAppOwner || isRoomModerator || (myMemberRecord?.canChangeVideo == true))
    val canUseRoomSearch = !isStealthMode && (isHost || isAppOwner || isRoomModerator)

    val currentIsHost by rememberUpdatedState(isHost)
    val currentHasPlaybackPermission by rememberUpdatedState(hasPlaybackPermission)

    fun isAuthorizedRemoteController(senderId: String): Boolean {
        if (senderId.isBlank() || senderId == "server" || senderId.startsWith("stealth_")) return false
        if (serverRoomHostId.isNotBlank() && senderId.equals(serverRoomHostId, ignoreCase = true)) return true
        val sender = roomUsers.find { it.id.equals(senderId, ignoreCase = true) } ?: return false
        return sender.isHost ||
            sender.canChangeVideo ||
            sender.role.contains("مضيف") ||
            sender.role.contains("مشرف") ||
            sender.role.contains("مالك")
    }

    // Keep local user's room-scoped host/role synced if serverRoomHostId resolves after initial frame
    LaunchedEffect(roomId, isHost, isStealthMode) {
        YouTubeRoomPlaybackHolder.updateHostRole(isHost)
        if (!isStealthMode) {
            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
            if (idx >= 0) {
                val prev = roomUsers[idx]
                val nextRole = when {
                    isHost -> "مضيف الغرفة 👑"
                    prev.role.contains("مشرف") -> prev.role
                    isAppOwner -> "مالك التطبيق 🛡️"
                    else -> "مشاهد"
                }
                val nextCanChange = isHost || isAppOwner || prev.canChangeVideo || nextRole.contains("مشرف")
                if (prev.isHost != isHost || prev.role != nextRole || prev.canChangeVideo != nextCanChange) {
                    roomUsers[idx] = prev.copy(
                        role = nextRole,
                        isHost = isHost,
                        canChangeVideo = nextCanChange
                    )
                }
            }
        }
    }

    LaunchedEffect(canUseRoomSearch) {
        if (!canUseRoomSearch) {
            isSearchModalOpen = false
            isDropdownOpen = false
            liveSearchSuggestions.clear()
        }
    }

    // Keep local user's voice/camera flags synced in roomUsers
    LaunchedEffect(isCameraActive, isFrontCamera, isIntercomTalking, micSensitivity) {
        val currentVoiceLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
        val idx = roomUsers.indexOfFirst { it.id == currentUserId }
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

    // Live Room Chat Messages State
    val chatMessages = remember(roomId) {
        mutableStateListOf(
            YouTubeChatMessage("1", "النظام", "مرحباً بك في غرفة $roomTitle! المشاهدة والدردشة متزامنة بالكامل ⚡", "الآن", false, Color(0xFF2563EB))
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(chatMessages.size, activeSubTab) {
        if (activeSubTab == YouTubeRoomSubTab.CHAT && chatMessages.isNotEmpty()) {
            try {
                chatListState.animateScrollToItem(chatMessages.size - 1)
            } catch (_: Throwable) {}
        }
    }

    fun applyVideoInWebView(vId: String, autoPlay: Boolean = true, seekSec: Float = 0f) {
        val cleanVId = vId.replace("'", "").trim()
        if (cleanVId.isEmpty()) return
        val js = """
            (function() {
                try {
                    if (typeof loadVideoById === 'function') {
                        loadVideoById('$cleanVId', ${if (autoPlay) "true" else "false"}, $seekSec);
                    }
                } catch(e) {}
            })();
        """.trimIndent()
        safeEvaluateJs(js)
    }

    fun upsertRemoteUser(
        uId: String,
        uName: String,
        role: String? = null,
        hasCam: Boolean? = null,
        isFront: Boolean? = null,
        isTalking: Boolean? = null,
        voiceLevel: Float? = null,
        avatarUrl: String = ""
    ) {
        if (uId.isBlank() || uId.equals(currentUserId, ignoreCase = true) || uId == "server" || uId.startsWith("stealth_")) return
        val safeName = uName.ifBlank { "مشاهد" }
        if (avatarUrl.isNotBlank()) {
            CloudflareClient.cacheUserAvatar(context, uId, safeName, avatarUrl)
        }
        val friendAvatar = friendsForInvite.find {
            it.id.equals(uId, ignoreCase = true) ||
                (safeName != "مشاهد" && (it.name.equals(safeName, ignoreCase = true) || it.username.equals(safeName, ignoreCase = true)))
        }?.avatarUrl.orEmpty()
        val resolvedAvatar = avatarUrl.ifBlank { friendAvatar }.ifBlank {
            CloudflareClient.getCachedUserAvatar(context, uId, safeName)
        }
        val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
        val palette = listOf(Color(0xFF2563EB), Color(0xFF7C3AED), Color(0xFF059669), Color(0xFFD97706), Color(0xFFDB2777))
        val avatarColor = palette[kotlin.math.abs(uId.lowercase().hashCode()) % palette.size]
        if (idx >= 0) {
            val prev = roomUsers[idx]
            val nextRole = role?.takeIf { it.isNotBlank() } ?: prev.role
            val nextIsHost = if (role != null) role.contains("مضيف") else prev.isHost
            val nextCanChange = if (role != null) {
                role.contains("مضيف") || role.contains("مشرف") || role.contains("مالك") || (prev.canChangeVideo && !role.equals("مشاهد"))
            } else {
                prev.canChangeVideo
            }
            roomUsers[idx] = prev.copy(
                name = if (safeName != "مشاهد") safeName else prev.name,
                role = nextRole,
                isHost = nextIsHost,
                canChangeVideo = nextCanChange,
                isOnline = true,
                hasCameraActive = hasCam ?: prev.hasCameraActive,
                isFrontCamera = isFront ?: prev.isFrontCamera,
                isSpeaking = isTalking ?: prev.isSpeaking,
                voiceLevel = voiceLevel ?: prev.voiceLevel,
                avatarUrl = resolvedAvatar.ifBlank { prev.avatarUrl }
            )
        } else {
            val initialRole = role?.takeIf { it.isNotBlank() } ?: "مشاهد"
            roomUsers.add(
                YouTubeRoomUser(
                    id = uId,
                    name = safeName,
                    role = initialRole,
                    isHost = initialRole.contains("مضيف"),
                    isOnline = true,
                    isSpeaking = isTalking ?: false,
                    hasCameraActive = hasCam ?: false,
                    isFrontCamera = isFront ?: true,
                    avatarBg = avatarColor,
                    canChangeVideo = initialRole.contains("مضيف") || initialRole.contains("مشرف") || initialRole.contains("مالك"),
                    voiceLevel = voiceLevel ?: 0.8f,
                    avatarUrl = resolvedAvatar
                )
            )
        }
    }

    // REAL ZEGO WALKIE-TALKIE AUDIO ROOM ID (unified .trim() identifier matching server & telemetry)
    val zegoAudioRoomId = remember(roomId) { roomId.trim() }

    var roomPermissionsReady by remember(roomId) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    // CLEAN-SLATE V2 REAL-TIME WEBSOCKET SYNCHRONIZATION CLIENT
    val syncSocket = remember(roomId) {
        YouTubeSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            isHostControllerProvider = { currentHasPlaybackPermission },
            onClockCalibrated = { offsetMs, halfRttMs ->
                serverClockOffsetMs = offsetMs
                halfRttLatencyMs = halfRttMs
                hasCalibratedClock = true
            },
            onSyncSnapshotReceived = { snapshot ->
                val isServerInit = snapshot.senderId == "server"
                val isServerValidatedMaster = !isServerInit && !currentIsHost &&
                    snapshot.serverTimeMs > 0L &&
                    snapshot.senderId.isNotBlank() &&
                    !snapshot.senderId.equals(currentUserId, ignoreCase = true)

                if (currentIsHost) {
                    // Host Isolation Rule: Host NEVER stops, pauses, or resets on guest joins or heartbeats
                    if (isServerInit && YouTubeRoomPlaybackHolder.currentVideo.id.isNotBlank()) {
                        Log.d("YTSyncDebug", "Host ignored server init snapshot because video is active")
                        return@YouTubeSyncWebSocket
                    }
                    if (!isServerInit && (!snapshot.explicitControl || !isAuthorizedRemoteController(snapshot.senderId))) {
                        Log.d("YTSyncDebug", "Host ignored non-authoritative packet from=${snapshot.senderId} action=${snapshot.action}")
                        return@YouTubeSyncWebSocket
                    }
                } else if (!isServerInit && !isAuthorizedRemoteController(snapshot.senderId) && !isServerValidatedMaster) {
                    Log.w("YTSyncDebug", "Viewer dropped unauthorized sync packet from=${snapshot.senderId}")
                    return@YouTubeSyncWebSocket
                }

                // Drop stale out-of-order sequence numbers unless switching videos, server init, or DO restarted (clock jumped forward)
                val isLikelyDoSeqReset = snapshot.serverTimeMs > 0L &&
                    masterUpdatedAtServerMs > 0L &&
                    snapshot.serverTimeMs > masterUpdatedAtServerMs + 5000L &&
                    snapshot.seq < lastAppliedSyncSeq
                if (snapshot.seq > 0L &&
                    snapshot.seq < lastAppliedSyncSeq &&
                    !isServerInit &&
                    !isLikelyDoSeqReset &&
                    snapshot.action != YouTubeSyncAction.CHANGE_VIDEO &&
                    snapshot.action != YouTubeSyncAction.SNAPSHOT
                ) {
                    Log.d("YTSyncDebug", "Dropped stale seq=${snapshot.seq} < last=$lastAppliedSyncSeq")
                    return@YouTubeSyncWebSocket
                }
                if (snapshot.seq > 0L) {
                    lastAppliedSyncSeq = snapshot.seq
                }

                val nowLocalMs = System.currentTimeMillis()
                if (!hasCalibratedClock && snapshot.serverTimeMs > 0L) {
                    serverClockOffsetMs = snapshot.serverTimeMs - nowLocalMs
                }

                val activeVid = snapshot.videoId.ifBlank { YouTubeRoomPlaybackHolder.currentVideo.id.trim() }
                if (activeVid.isBlank()) return@YouTubeSyncWebSocket

                val effIsPlaying = snapshot.isPlaying
                val effPlaybackRate = if (effIsPlaying) snapshot.playbackRate.coerceAtLeast(0.5f) else 0f
                val effMasterPos = snapshot.masterPositionSec.coerceAtLeast(0f)
                val effLastUpdatedServerMs = snapshot.lastUpdatedServerMs.takeIf { it > 0L }
                    ?: (nowLocalMs + serverClockOffsetMs)

                hasReceivedMasterState = true
                masterVideoId = activeVid
                masterPositionSec = effMasterPos
                masterUpdatedAtServerMs = effLastUpdatedServerMs
                masterIsPlaying = effIsPlaying
                masterPlaybackRate = effPlaybackRate

                val targetTime = computeExpectedMasterTime()
                lastRemoteSyncAppliedAt = nowLocalMs

                val alreadyLoaded = YouTubeRoomPlaybackHolder.currentVideo.id == activeVid
                Log.d(
                    "YTSyncDebug",
                    "Apply snapshot action=${snapshot.action} seq=${snapshot.seq} vid=$activeVid loaded=$alreadyLoaded target=${"%.2f".format(targetTime)} play=$effIsPlaying"
                )
                if (!alreadyLoaded) {
                    val item = YouTubeVideoItem(
                        id = activeVid,
                        title = snapshot.videoTitle.ifBlank { YouTubeRoomPlaybackHolder.currentVideo.title.ifBlank { "فيديو يوتيوب متزامن" } },
                        channelTitle = "مشاهدة متزامنة",
                        duration = "مباشر",
                        viewCount = "متزامن",
                        publishedTime = "الآن",
                        thumbnailUrl = "https://img.youtube.com/vi/$activeVid/hqdefault.jpg"
                    )
                    YouTubeRoomPlaybackHolder.applyRemoteState(holdDurationMs = 1100L) {
                        YouTubeRoomPlaybackHolder.selectAndLoadVideo(
                            context = context,
                            roomId = roomId,
                            video = item,
                            autoPlay = effIsPlaying,
                            seekSec = targetTime,
                            fromRemoteSync = true
                        )
                    }
                } else {
                    val drift = kotlin.math.abs(YouTubeRoomPlaybackHolder.currentPositionSec - targetTime)
                    val isExplicitJump = snapshot.action == YouTubeSyncAction.SEEK ||
                        snapshot.action == YouTubeSyncAction.CHANGE_VIDEO ||
                        (snapshot.action == YouTubeSyncAction.SNAPSHOT && isServerInit)
                    val isExplicitPlayPause = snapshot.action == YouTubeSyncAction.PLAY ||
                        snapshot.action == YouTubeSyncAction.PAUSE
                    val bufferingNow = YouTubeRoomPlaybackHolder.isBufferingNow() ||
                        YouTubeRoomPlaybackHolder.isResolvingStream
                    val seekCooldownElapsed = (nowLocalMs - YouTubeRoomPlaybackHolder.lastSeekIssuedAtMs) >= 5500L
                    val playCmdGraceElapsed = (nowLocalMs - YouTubeRoomPlaybackHolder.lastPlayCommandAtMs) >= 2500L
                    val videoLoadGraceElapsed = (nowLocalMs - YouTubeRoomPlaybackHolder.lastVideoLoadedAtMs) >= 3500L

                    val shouldSeek = when {
                        isExplicitJump -> drift >= 2.0f
                        isExplicitPlayPause -> drift >= 2.5f && !bufferingNow
                        else -> drift >= 4.5f && !bufferingNow && seekCooldownElapsed
                    }
                    val alreadyPendingSameSeek = YouTubeRoomPlaybackHolder.pendingSeekSec > 0.5f &&
                        kotlin.math.abs(YouTubeRoomPlaybackHolder.pendingSeekSec - targetTime) <= 2.5f

                    val actualMatches = YouTubeRoomPlaybackHolder.isUnderlyingPlayerActuallyPlaying() == effIsPlaying
                    val playerActiveReady = YouTubeRoomPlaybackHolder.isMediaPrepared ||
                        (YouTubeRoomPlaybackHolder.useWebViewFallback && YouTubeRoomPlaybackHolder.isWebPlayerReady)

                    YouTubeRoomPlaybackHolder.applyRemoteState(holdDurationMs = 1200L) {
                        if (shouldSeek && !alreadyPendingSameSeek) {
                            YouTubeRoomPlaybackHolder.seekTo(
                                targetSec = targetTime,
                                fromRemoteSync = true,
                                fromDriftCorrection = !isExplicitJump && !isExplicitPlayPause
                            )
                        }
                        if (effIsPlaying != YouTubeRoomPlaybackHolder.isPlaying) {
                            webViewRecoveryAttempts = 0
                            YouTubeRoomPlaybackHolder.setPlaybackPlaying(
                                context = context,
                                play = effIsPlaying,
                                fromSystemInterrupt = true,
                                fromRemoteSync = true
                            )
                        } else if (!currentIsHost &&
                            !bufferingNow &&
                            playerActiveReady &&
                            !actualMatches &&
                            (isExplicitJump || isExplicitPlayPause || (playCmdGraceElapsed && videoLoadGraceElapsed))
                        ) {
                            YouTubeRoomPlaybackHolder.forceReapplyPlaybackToUnderlyingPlayer(
                                context = context,
                                play = effIsPlaying,
                                seekSec = if (shouldSeek && !alreadyPendingSameSeek) targetTime else null
                            )
                        }
                    }
                }
            },
            onChatMessageReceived = { newMsg ->
                val uniqueId = if (chatMessages.any { it.id == newMsg.id }) {
                    "${newMsg.id}_${java.util.UUID.randomUUID().toString().take(6)}"
                } else newMsg.id
                if (newMsg.text.startsWith("[IMAGE]:")) {
                    val imgUri = newMsg.text.removePrefix("[IMAGE]:")
                    chatMessages.add(newMsg.copy(id = uniqueId, text = "📷 صورة", imageUrl = imgUri))
                } else if (newMsg.text.startsWith("[AUDIO]:")) {
                    val rawAudio = newMsg.text.removePrefix("[AUDIO]:")
                    val parts = rawAudio.split("|")
                    val aUrl = parts.getOrNull(0).orEmpty()
                    val aDur = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    chatMessages.add(
                        newMsg.copy(
                            id = uniqueId,
                            text = "🎤 رسالة صوتية",
                            audioUrl = aUrl,
                            audioDurationSec = aDur
                        )
                    )
                } else {
                    chatMessages.add(newMsg.copy(id = uniqueId))
                }
                if (activeSubTab != YouTubeRoomSubTab.CHAT) {
                    unreadChatCount++
                }
            },
            onStateRequestedDetailed = { client, requesterId ->
                if (!isStealthMode) {
                    val nowMs = System.currentTimeMillis()
                    val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (currentIsHost) "مضيف الغرفة 👑" else "مشاهد"
                    val curLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking, curLevel, currentUserAvatar)
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    val isSoleOwnerController = isAppOwner && !roomUsers.any { it.isHost && it.id != currentUserId }
                    if ((currentIsHost || isSoleOwnerController) && (nowMs - lastStateReplyAtMs >= 400L)) {
                        lastStateReplyAtMs = nowMs
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                        client.broadcastVideoAudioShareState(YouTubeRoomPlaybackHolder.shareVideoAudioEnabled)
                        val activeV = YouTubeRoomPlaybackHolder.currentVideo
                        if (activeV.id.isNotBlank()) {
                            client.sendHostSyncEvent(
                                action = YouTubeSyncAction.SNAPSHOT,
                                videoId = activeV.id,
                                videoTitle = activeV.title,
                                positionSec = YouTubeRoomPlaybackHolder.currentPositionSec,
                                isPlaying = YouTubeRoomPlaybackHolder.isPlaying,
                                targetUserId = requesterId
                            )
                        }
                    }
                }
            },
            onMemberActionReceived = { targetId, action ->
                if (targetId.equals(currentUserId, ignoreCase = true)) {
                    when (action) {
                        "KICK" -> {
                            Toast.makeText(context, "تم إخراجك من الغرفة بواسطة المشرف", Toast.LENGTH_LONG).show()
                            isRoomDisposed = true
                            YouTubeRoomPlaybackHolder.releaseRoom(context.applicationContext, roomId)
                            onBack()
                        }
                        "MUTE_VOICE" -> {
                            isIntercomTalking = false
                            ZegoCallManager.stopPublishingAudio()
                            ZegoCallManager.setMicrophoneMute(true)
                            RealVoipEngine.setMute(true)
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                            Toast.makeText(context, "تم كتم صوت المايكروفون الخاص بك من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
                        }
                        "UNMUTE_VOICE" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                            Toast.makeText(context, "تم رفع الكتم عن المايكروفون الخاص بك 🎙️", Toast.LENGTH_SHORT).show()
                        }
                        "MUTE_CHAT" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                            Toast.makeText(context, "تم تقييد الدردشة لك من قبل المشرف 🚫", Toast.LENGTH_SHORT).show()
                        }
                        "UNMUTE_CHAT" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                            Toast.makeText(context, "تم السماح لك بالدردشة مرة أخرى 💬", Toast.LENGTH_SHORT).show()
                        }
                        "ALLOW_VIDEO" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            Toast.makeText(context, "منحك المشرف صلاحية التحكم في الفيديو 🎬", Toast.LENGTH_SHORT).show()
                        }
                        "RESTRICT_VIDEO" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            Toast.makeText(context, "تم تقييد صلاحية التحكم في الفيديو 🔒", Toast.LENGTH_SHORT).show()
                        }
                        "SET_MODERATOR" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            Toast.makeText(context, "تمت ترقيتك إلى مشرف الغرفة 🛡️", Toast.LENGTH_SHORT).show()
                        }
                        "DEMOTE" -> {
                            val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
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
            onVoiceStateReceived = { uId, uName, isTalking ->
                upsertRemoteUser(uId = uId, uName = uName, isTalking = isTalking)
                if (isTalking && roomPermissionsReady && !hasJoinedZegoAudio && !isRoomDisposed) {
                    hasJoinedZegoAudio = true
                    try {
                        ZegoCallManager.joinWatchParty(
                            context = context.applicationContext,
                            roomId = zegoAudioRoomId,
                            userId = currentUserId,
                            userName = currentUserName,
                            isStealthMode = isStealthMode,
                            roomType = "youtube"
                        )
                    } catch (_: Throwable) {}
                }
            },
            onCameraStateReceived = { uId, uName, isCamActive, isFront ->
                upsertRemoteUser(uId = uId, uName = uName, hasCam = isCamActive, isFront = isFront)
            },
            onPresenceReceived = { uId, uName, status ->
                if (status == "offline") {
                    roomUsers.removeAll { it.id == uId }
                    remoteProtectedRoomUsers.remove(uId)
                    AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.values.any { it })
                } else {
                    upsertRemoteUser(uId = uId, uName = uName)
                }
            },
            onMemberHelloReceived = { uId, uName, role, hasCam, isFront, isTalking, avatarUrl ->
                upsertRemoteUser(uId, uName, role, hasCam, isFront, isTalking, avatarUrl = avatarUrl)
            },
            onConnectionStateChanged = { connected ->
                isSyncConnected = connected
            },
            onVoiceLevelReceived = { uId, isTalking, vLevel ->
                val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
                if (idx >= 0) {
                    roomUsers[idx] = roomUsers[idx].copy(
                        isSpeaking = isTalking,
                        voiceLevel = vLevel
                    )
                }
            },
            onCameraLayoutReceived = { layoutModeStr, boxSizeStr, boxShapeStr ->
                if (!currentIsHost) {
                    runCatching { YouTubeCameraLayoutMode.valueOf(layoutModeStr) }.getOrNull()?.let { cameraLayoutMode = it }
                    runCatching { CameraBoxSize.valueOf(boxSizeStr) }.getOrNull()?.let { cameraBoxSize = it }
                    runCatching { CameraBoxShape.valueOf(boxShapeStr) }.getOrNull()?.let { cameraBoxShape = it }
                }
            },
            onRoomClosed = {
                if (!isRoomDisposed) {
                    isRoomDisposed = true
                    Toast.makeText(context, "تم حذف وإغلاق الغرفة من قبل الإدارة أو المضيف", Toast.LENGTH_LONG).show()
                    YouTubeRoomPlaybackHolder.releaseRoom(context.applicationContext, roomId)
                    try {
                        ZegoCallManager.stopWatchPartyCamera()
                        ZegoCallManager.stopPublishingAudio()
                        ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                        RealVoipEngine.stopVoipSession(context.applicationContext, zegoAudioRoomId)
                    } catch (_: Throwable) {}
                    onBack()
                }
            },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (!uId.equals(currentUserId, ignoreCase = true) && !uId.startsWith("stealth_")) {
                    if (preventShot) {
                        remoteProtectedRoomUsers[uId] = true
                    } else {
                        remoteProtectedRoomUsers.remove(uId)
                    }
                    AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.values.any { it })
                }
            },
            onVideoAudioShareStateReceived = { isShared, _ ->
                if (!currentIsHost) {
                    YouTubeRoomPlaybackHolder.applyRemoteVideoAudioShared(isShared)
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
        Log.d("YouTubeRoomScreen", "[ANDROID-PERM] cameraPermissionLauncher result: granted=$isGranted")
        if (isStealthMode) {
            isCameraActive = false
            return@rememberLauncherForActivityResult
        }
        if (isGranted) {
            isCameraActive = true
            hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
            Toast.makeText(context, "تم تفعيل الكاميرا 📹", Toast.LENGTH_SHORT).show()
        } else {
            Log.e("YouTubeRoomScreen", "[ANDROID-PERM] CAMERA permission denied in YouTubeRoomScreen")
            Toast.makeText(context, "يرجى منح إذن الكاميرا للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (isStealthMode) {
            isIntercomTalking = false
            return@rememberLauncherForActivityResult
        }
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        Log.d("YouTubeRoomScreen", "[ANDROID-PERM] audioPermissionLauncher result: micGranted=$micGranted grants=$grants")
        if (micGranted) {
            if (isPushToTalkMode) {
                Toast.makeText(context, "تم تفعيل إذن الميكروفون، اضغط مطولاً للتحدث 🎙️", Toast.LENGTH_SHORT).show()
            } else {
                hasJoinedZegoAudio = true
                isIntercomTalking = true
                try {
                    ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                    ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
                } catch (_: Throwable) {}
                val level = ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f)
                syncSocket.broadcastVoiceState(true, level)
                Toast.makeText(context, "تم تفعيل الميكروفون 🎙️", Toast.LENGTH_SHORT).show()
            }
        } else {
            isIntercomTalking = false
            Log.e("YouTubeRoomScreen", "[ANDROID-PERM] RECORD_AUDIO permission denied in YouTubeRoomScreen")
            Toast.makeText(context, "يرجى منح إذن الميكروفون للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (isStealthMode) return@rememberLauncherForActivityResult
        if (uri != null) {
            isSendingImage = true
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        val fileName = "yt_img_${System.currentTimeMillis()}.jpg"
                        CloudflareClient.uploadMediaFile(context, bytes, fileName, "image/jpeg") { ok, r2Url ->
                            coroutineScope.launch(Dispatchers.Main) {
                                isSendingImage = false
                                if (ok && !r2Url.isNullOrBlank()) {
                                    chatMessages.add(
                                        YouTubeChatMessage(
                                            id = "ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
                                            sender = currentUserName,
                                            text = "📷 صورة",
                                            time = "الآن",
                                            isMe = true,
                                            imageUrl = r2Url
                                        )
                                    )
                                    syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                                } else {
                                    Toast.makeText(context, "تعذر رفع الصورة: تحقق من الاتصال", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            isSendingImage = false
                            Toast.makeText(context, "تعذر قراءة الصورة المختارة", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        isSendingImage = false
                        Toast.makeText(context, "تعذر رفع الصورة", Toast.LENGTH_SHORT).show()
                    }
                }
            }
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
                    val fileName = "yt_voice_${System.currentTimeMillis()}.m4a"
                    CloudflareClient.uploadMediaFile(context, bytes, fileName, "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(
                                    YouTubeChatMessage(
                                        id = "ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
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
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
        try {
            val dir = File(context.cacheDir, "room_voice_notes").apply { mkdirs() }
            val outFile = File(dir, "yt_voice_${System.currentTimeMillis()}.m4a")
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
                roomType = "youtube",
                eventTag = if (isCameraActive) "CAM_OFF_TAP_YOUTUBE" else "CAM_ON_TAP_YOUTUBE",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
        if (isStealthMode) {
            isCameraActive = false
            Toast.makeText(context, "وضع التخفي مفعّل: أنت تشاهد بصمت كامل بدون الظهور للجميع 👻", Toast.LENGTH_SHORT).show()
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
                hasJoinedZegoAudio = true
                ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
                syncSocket.broadcastCameraState(true, isFrontCamera)
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun setIntercomTalkingState(talk: Boolean) {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "youtube",
                eventTag = if (talk) "MIC_ON_TAP_YOUTUBE" else "MIC_OFF_TAP_YOUTUBE",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
        if (isStealthMode) {
            isIntercomTalking = false
            Toast.makeText(context, "وضع التخفي مفعّل: أنت تستمع بصمت كامل بدون الظهور للجميع 👻", Toast.LENGTH_SHORT).show()
            return
        }
        val myUser = roomUsers.find { it.id == currentUserId }
        if (myUser?.isMutedVoice == true && talk) {
            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
            return
        }
        if (talk) {
            val hasMicPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBtConnectPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else true
            Log.d("YouTubeRoomScreen", "[ANDROID-PERM] setIntercomTalkingState(talk=true): RECORD_AUDIO=$hasMicPerm BLUETOOTH_CONNECT=$hasBtConnectPerm")

            if (!hasMicPerm) {
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtConnectPerm && !hasRequestedBtConnectThisSession) {
                    needed.add(Manifest.permission.BLUETOOTH_CONNECT)
                    hasRequestedBtConnectThisSession = true
                }
                audioPermissionLauncher.launch(needed.toTypedArray())
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtConnectPerm && !hasRequestedBtConnectThisSession) {
                hasRequestedBtConnectThisSession = true
                audioPermissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            }

            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            } catch (_: Throwable) {}
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            val level = ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f)
            syncSocket.broadcastVoiceState(true, level)
        } else {
            isIntercomTalking = false
            if (hasJoinedZegoAudio) {
                try {
                    ZegoCallManager.stopPublishingAudio()
                } catch (_: Throwable) {}
            }
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
    }

    fun toggleIntercomWithPermission() {
        setIntercomTalkingState(!isIntercomTalking)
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
                roomType = "youtube"
            )
        } catch (_: Throwable) {}
    }

    // Request RECORD_AUDIO and CAMERA permissions immediately on room entry BEFORE Zego initializes/joins
    LaunchedEffect(roomId) {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "youtube",
                eventTag = "ROOM_ENTER_YOUTUBE",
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

    // Join Zego Watch-Party room ONLY after runtime permissions check finishes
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
                roomType = "youtube"
            )
        } catch (_: Throwable) {}
    }

    // Connect WebSocket immediately, mount WebView early, and fetch authoritative initial state
    LaunchedEffect(roomId) {
        try {
            if (!isRoomDisposed) {
                isWebViewMounted = true
            }
            if (initialVideoId.isNotBlank()) {
                YouTubeRoomPlaybackHolder.prewarmVideo(context, initialVideoId.trim())
            }
            syncSocket.connect()
            YouTubeRoomManager.recordVisitedRoom(
                context = context.applicationContext,
                roomId = roomId,
                roomCode = roomCode,
                title = roomTitle,
                hostName = serverRoomHostName,
                hostId = serverRoomHostId,
                videoId = initialVideoId,
                currentVideoTitle = currentVideo.title,
                privacyMode = serverRoomPrivacyMode
            )
            YouTubeRoomManager.getRoomLatest(context.applicationContext, roomId) { latestRoom ->
                if (isRoomDisposed) return@getRoomLatest
                if (latestRoom != null) {
                    if (latestRoom.hostId.isNotBlank()) serverRoomHostId = latestRoom.hostId
                    if (latestRoom.hostName.isNotBlank()) serverRoomHostName = latestRoom.hostName
                    serverRoomPrivacyMode = latestRoom.privacyMode
                    YouTubeRoomManager.recordVisitedRoom(context.applicationContext, latestRoom)
                    if (latestRoom.videoId.isNotBlank()) {
                        YouTubeRoomPlaybackHolder.prewarmVideo(context, latestRoom.videoId)
                        val changed = latestRoom.videoId != YouTubeRoomPlaybackHolder.currentVideo.id
                        if (changed && !hasReceivedMasterState && (YouTubeRoomPlaybackHolder.currentVideo.id.isBlank() || lastRemoteSyncAppliedAt == 0L)) {
                            lastRemoteSyncAppliedAt = System.currentTimeMillis()
                            val elapsedSinceHttpUpdate = if (latestRoom.isPlaying && latestRoom.playbackUpdatedAt > 0L) {
                                ((System.currentTimeMillis() - latestRoom.playbackUpdatedAt).coerceIn(0L, 6 * 3600_000L)) / 1000f
                            } else 0f
                            val estPosSec = (latestRoom.positionSec + elapsedSinceHttpUpdate).coerceAtLeast(0f)
                            val latestItem = YouTubeVideoItem(
                                id = latestRoom.videoId,
                                title = latestRoom.currentVideoTitle.ifBlank { "فيديو يوتيوب متزامن" },
                                channelTitle = "مشاهدة متزامنة",
                                duration = "مباشر",
                                viewCount = "متزامن",
                                publishedTime = "الآن",
                                thumbnailUrl = latestRoom.thumbnailUrl.ifBlank { "https://img.youtube.com/vi/${latestRoom.videoId}/hqdefault.jpg" }
                            )
                            YouTubeRoomPlaybackHolder.selectAndLoadVideo(
                                context = context,
                                roomId = roomId,
                                video = latestItem,
                                autoPlay = if (currentIsHost) {
                                    if (YouTubeRoomPlaybackHolder.currentVideo.id.isBlank()) true else YouTubeRoomPlaybackHolder.isPlaying
                                } else {
                                    if (hasReceivedMasterState) masterIsPlaying else latestRoom.isPlaying
                                },
                                seekSec = if (!currentIsHost) {
                                    if (hasReceivedMasterState) computeExpectedMasterTime() else estPosSec
                                } else YouTubeRoomPlaybackHolder.pendingSeekSec,
                                fromRemoteSync = !currentIsHost
                            )
                        }
                    }
                }
            }
            if (!isStealthMode && !isRoomDisposed) {
                delay(250)
                val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (currentIsHost) "مضيف الغرفة 👑" else "مشاهد"
                syncSocket.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking, avatarUrl = currentUserAvatar)
                syncSocket.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                if (currentIsHost) {
                    syncSocket.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                    syncSocket.broadcastVideoAudioShareState(YouTubeRoomPlaybackHolder.shareVideoAudioEnabled)
                    val activeV = YouTubeRoomPlaybackHolder.currentVideo
                    if (activeV.id.isNotBlank() && (YouTubeRoomPlaybackHolder.isMediaPrepared || YouTubeRoomPlaybackHolder.currentPositionSec > 0f)) {
                        syncSocket.sendHostSyncEvent(
                            action = YouTubeSyncAction.SNAPSHOT,
                            videoId = activeV.id,
                            videoTitle = activeV.title,
                            positionSec = YouTubeRoomPlaybackHolder.currentPositionSec,
                            isPlaying = YouTubeRoomPlaybackHolder.isPlaying
                        )
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    // Ensure WebSocket upgrades its role query param if host/moderator authority resolves after initial socket open
    LaunchedEffect(roomId, hasPlaybackPermission) {
        syncSocket.ensureRoleConnection(hasPlaybackPermission)
    }

    // Reconcile guests quietly without interrupting buffering, and gently self-heal Host unexpected micro-pauses
    LaunchedEffect(roomId) {
        var lastUnbufferedReconcileAtMs = 0L
        var lastWatchdogKickAtMs = 0L
        var lastHostAutoResumeAtMs = 0L
        YouTubeRoomPlaybackHolder.liveMasterStateProvider = {
            Triple(hasReceivedMasterState, computeExpectedMasterTime(), masterIsPlaying)
        }
        YouTubeRoomPlaybackHolder.onPlayerReadyOrUnbuffered = {
            val nowMs = System.currentTimeMillis()
            if (!currentIsHost &&
                !currentHasPlaybackPermission &&
                hasReceivedMasterState &&
                !isRoomDisposed &&
                !YouTubeRoomPlaybackHolder.isBufferingNow() &&
                (nowMs - lastUnbufferedReconcileAtMs >= 2500L)
            ) {
                lastUnbufferedReconcileAtMs = nowMs
                val expectedTime = computeExpectedMasterTime()
                val drift = kotlin.math.abs(YouTubeRoomPlaybackHolder.currentPositionSec - expectedTime)
                val seekAllowed = drift >= 4.5f && (nowMs - YouTubeRoomPlaybackHolder.lastSeekIssuedAtMs >= 5500L)
                val actualMismatch = YouTubeRoomPlaybackHolder.isUnderlyingPlayerActuallyPlaying() != masterIsPlaying
                val holderMismatch = YouTubeRoomPlaybackHolder.isPlaying != masterIsPlaying
                val gracePassed = (nowMs - YouTubeRoomPlaybackHolder.lastVideoLoadedAtMs >= 3500L) &&
                    (nowMs - YouTubeRoomPlaybackHolder.lastPlayCommandAtMs >= 2500L)
                Log.d("YTSyncDebug", "Viewer silent reconcile drift=${"%.2f".format(drift)}s masterPlay=$masterIsPlaying localPlay=${YouTubeRoomPlaybackHolder.isPlaying}")
                YouTubeRoomPlaybackHolder.applyRemoteState(holdDurationMs = 1200L) {
                    if (seekAllowed) {
                        YouTubeRoomPlaybackHolder.seekTo(expectedTime, fromRemoteSync = true, fromDriftCorrection = true)
                    }
                    if (holderMismatch || (actualMismatch && gracePassed)) {
                        webViewRecoveryAttempts = 0
                        YouTubeRoomPlaybackHolder.forceReapplyPlaybackToUnderlyingPlayer(
                            context = context,
                            play = masterIsPlaying,
                            seekSec = if (seekAllowed) expectedTime else null
                        )
                    }
                }
            }
        }
        while (!isRoomDisposed) {
            delay(1500L)
            val nowMs = System.currentTimeMillis()
            val playerReady = YouTubeRoomPlaybackHolder.isMediaPrepared ||
                (YouTubeRoomPlaybackHolder.useWebViewFallback && YouTubeRoomPlaybackHolder.isWebPlayerReady)
            val bufferingNow = YouTubeRoomPlaybackHolder.isBufferingNow()
            val videoGraceElapsed = (nowMs - YouTubeRoomPlaybackHolder.lastVideoLoadedAtMs >= 3500L)
            val playGraceElapsed = (nowMs - YouTubeRoomPlaybackHolder.lastPlayCommandAtMs >= 2500L)

            if (currentIsHost) {
                // Host self-heal: if Host expects video playing and WebView/Exo stalled paused unexpectedly, gently resume without seeking
                if (YouTubeRoomPlaybackHolder.currentVideo.id.isNotBlank() &&
                    !YouTubeRoomPlaybackHolder.isResolvingStream &&
                    YouTubeRoomPlaybackHolder.isPlaying &&
                    playerReady &&
                    !bufferingNow &&
                    videoGraceElapsed &&
                    playGraceElapsed &&
                    (nowMs - YouTubeRoomPlaybackHolder.lastLocalControlAtMs >= 2500L) &&
                    !YouTubeRoomPlaybackHolder.isUnderlyingPlayerActuallyPlaying() &&
                    (nowMs - lastHostAutoResumeAtMs >= 2500L)
                ) {
                    lastHostAutoResumeAtMs = nowMs
                    YouTubeRoomPlaybackHolder.forceReapplyPlaybackToUnderlyingPlayer(
                        context = context,
                        play = true,
                        seekSec = null
                    )
                }
            } else if (hasReceivedMasterState &&
                masterVideoId.isNotBlank() &&
                !YouTubeRoomPlaybackHolder.isResolvingStream &&
                YouTubeRoomPlaybackHolder.currentVideo.id == masterVideoId &&
                playerReady &&
                !bufferingNow &&
                videoGraceElapsed
            ) {
                val expectedTime = computeExpectedMasterTime()
                val drift = kotlin.math.abs(YouTubeRoomPlaybackHolder.currentPositionSec - expectedTime)
                val holderMismatch = YouTubeRoomPlaybackHolder.isPlaying != masterIsPlaying
                val actualMismatch = YouTubeRoomPlaybackHolder.isUnderlyingPlayerActuallyPlaying() != masterIsPlaying
                val seekAllowed = drift >= 4.5f &&
                    YouTubeRoomPlaybackHolder.pendingSeekSec <= 0.5f &&
                    (nowMs - YouTubeRoomPlaybackHolder.lastSeekIssuedAtMs >= 5500L)

                if ((holderMismatch || (actualMismatch && playGraceElapsed)) && (nowMs - lastWatchdogKickAtMs >= 2500L)) {
                    lastWatchdogKickAtMs = nowMs
                    YouTubeRoomPlaybackHolder.forceReapplyPlaybackToUnderlyingPlayer(
                        context = context,
                        play = masterIsPlaying,
                        seekSec = if (seekAllowed) expectedTime else null
                    )
                } else if (seekAllowed && (nowMs - lastWatchdogKickAtMs >= 4500L)) {
                    lastWatchdogKickAtMs = nowMs
                    YouTubeRoomPlaybackHolder.seekTo(expectedTime, fromRemoteSync = true, fromDriftCorrection = true)
                }
            }
        }
    }

    // Late-joiner safety net: keep requesting live state from Host & DO until the first authoritative snapshot arrives
    LaunchedEffect(roomId, isHost, hasReceivedMasterState) {
        if (!isHost && !hasReceivedMasterState && !isRoomDisposed) {
            var attempts = 0
            while (!isRoomDisposed && !hasReceivedMasterState && !currentIsHost) {
                delay(if (attempts == 0) 900L else 2500L)
                attempts++
                if (isRoomDisposed || hasReceivedMasterState || currentIsHost) break
                syncSocket.requestCurrentState(allowStealth = isStealthMode)
                if (attempts % 2 == 0) {
                    YouTubeRoomManager.getRoomLatest(context.applicationContext, roomId) { latestRoom ->
                        if (isRoomDisposed || hasReceivedMasterState || latestRoom == null) return@getRoomLatest
                        if (latestRoom.hostId.isNotBlank()) serverRoomHostId = latestRoom.hostId
                        if (latestRoom.hostName.isNotBlank()) serverRoomHostName = latestRoom.hostName
                        if (latestRoom.videoId.isNotBlank() && latestRoom.videoId != YouTubeRoomPlaybackHolder.currentVideo.id) {
                            val elapsedSinceHttp = if (latestRoom.isPlaying && latestRoom.playbackUpdatedAt > 0L) {
                                ((System.currentTimeMillis() - latestRoom.playbackUpdatedAt).coerceIn(0L, 6 * 3600_000L)) / 1000f
                            } else 0f
                            val estPos = (latestRoom.positionSec + elapsedSinceHttp).coerceAtLeast(0f)
                            val fallbackItem = YouTubeVideoItem(
                                id = latestRoom.videoId,
                                title = latestRoom.currentVideoTitle.ifBlank { "فيديو يوتيوب متزامن" },
                                channelTitle = "مشاهدة متزامنة",
                                duration = "مباشر",
                                viewCount = "متزامن",
                                publishedTime = "الآن",
                                thumbnailUrl = latestRoom.thumbnailUrl.ifBlank { "https://img.youtube.com/vi/${latestRoom.videoId}/hqdefault.jpg" }
                            )
                            YouTubeRoomPlaybackHolder.selectAndLoadVideo(
                                context = context,
                                roomId = roomId,
                                video = fallbackItem,
                                autoPlay = latestRoom.isPlaying,
                                seekSec = estPos,
                                fromRemoteSync = true
                            )
                        }
                    }
                }
            }
        }
    }

    // Periodic Heartbeat Sync: Active room Host (or sole App Owner controlling empty-host room) broadcasts light drift-correction heartbeats every 2 seconds
    LaunchedEffect(roomId, isHost, isAppOwner, isStealthMode) {
        if ((isHost || isAppOwner) && !isStealthMode) {
            while (true) {
                delay(2000)
                val otherHostPresent = !isHost && roomUsers.any { it.isHost && it.id != currentUserId }
                val activeV = YouTubeRoomPlaybackHolder.currentVideo
                if (!otherHostPresent &&
                    activeV.id.isNotBlank() &&
                    !isRoomDisposed &&
                    (YouTubeRoomPlaybackHolder.isMediaPrepared || YouTubeRoomPlaybackHolder.useWebViewFallback)
                ) {
                    syncSocket.sendHostSyncEvent(
                        action = YouTubeSyncAction.HEARTBEAT,
                        videoId = activeV.id,
                        videoTitle = activeV.title,
                        positionSec = YouTubeRoomPlaybackHolder.currentPositionSec,
                        isPlaying = YouTubeRoomPlaybackHolder.isPlaying
                    )
                }
            }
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
        YouTubeRoomPlaybackHolder.releaseRoom(context.applicationContext, roomId)
        try { syncSocket.disconnect() } catch (_: Throwable) {}
        try {
            ZegoCallManager.stopWatchPartyCamera()
            ZegoCallManager.stopPublishingAudio()
            ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
            RealVoipEngine.stopVoipSession(context.applicationContext, zegoAudioRoomId)
        } catch (_: Throwable) {}
        onBack()
    }

    DisposableEffect(roomId, zegoAudioRoomId) {
        onDispose {
            // Only detach view wrappers here; do NOT tear down playback/audio on backgrounding or rotation!
            YouTubeRoomPlaybackHolder.onPlayerReadyOrUnbuffered = null
            YouTubeRoomPlaybackHolder.liveMasterStateProvider = null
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
                YouTubeRoomPlaybackHolder.releaseRoom(context.applicationContext, roomId)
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

    // Seeking & Playback Control Functions (exclusively invoked from Room Settings / Controls)
    fun performSeek(targetSeconds: Float) {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "تقديم وتأخير الفيديو متاح لصاحب الغرفة أو من لديه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val safeTarget = targetSeconds.coerceIn(0f, YouTubeRoomPlaybackHolder.totalDurationSec.coerceAtLeast(1f))
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        YouTubeRoomPlaybackHolder.seekTo(safeTarget)
        val activeV = YouTubeRoomPlaybackHolder.currentVideo
        hasReceivedMasterState = true
        masterVideoId = activeV.id
        masterPositionSec = safeTarget
        masterUpdatedAtServerMs = System.currentTimeMillis() + serverClockOffsetMs
        masterIsPlaying = YouTubeRoomPlaybackHolder.isPlaying
        masterPlaybackRate = if (masterIsPlaying) 1f else 0f
        if (activeV.id.isNotBlank()) {
            YouTubeRoomManager.updateRoomVideo(context, roomId, activeV.id, activeV.title, isPlaying = YouTubeRoomPlaybackHolder.isPlaying, positionSec = safeTarget)
        }
        syncSocket.sendHostSyncEvent(
            action = YouTubeSyncAction.SEEK,
            videoId = activeV.id,
            videoTitle = activeV.title,
            positionSec = safeTarget,
            isPlaying = YouTubeRoomPlaybackHolder.isPlaying
        )
    }

    fun togglePlayback() {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "التحكم بتشغيل وإيقاف الفيديو متاح لصاحب الغرفة أو من لديه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val holderPlaying = YouTubeRoomPlaybackHolder.isPlaying
        val playerReady = YouTubeRoomPlaybackHolder.isMediaPrepared ||
            (YouTubeRoomPlaybackHolder.useWebViewFallback && YouTubeRoomPlaybackHolder.isWebPlayerReady)
        val actuallyPausedUnexpectedly = holderPlaying &&
            playerReady &&
            !YouTubeRoomPlaybackHolder.isResolvingStream &&
            !YouTubeRoomPlaybackHolder.isBufferingNow() &&
            !YouTubeRoomPlaybackHolder.isUnderlyingPlayerActuallyPlaying()
        val nextPlay = if (actuallyPausedUnexpectedly) true else !holderPlaying
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        YouTubeRoomPlaybackHolder.setPlaybackPlaying(context, nextPlay)
        val activeV = YouTubeRoomPlaybackHolder.currentVideo
        hasReceivedMasterState = true
        masterVideoId = activeV.id
        masterPositionSec = YouTubeRoomPlaybackHolder.currentPositionSec
        masterUpdatedAtServerMs = System.currentTimeMillis() + serverClockOffsetMs
        masterIsPlaying = nextPlay
        masterPlaybackRate = if (nextPlay) 1f else 0f
        if (activeV.id.isNotBlank()) {
            YouTubeRoomManager.updateRoomVideo(context, roomId, activeV.id, activeV.title, isPlaying = nextPlay, positionSec = YouTubeRoomPlaybackHolder.currentPositionSec)
        }
        syncSocket.sendHostSyncEvent(
            action = if (nextPlay) YouTubeSyncAction.PLAY else YouTubeSyncAction.PAUSE,
            videoId = activeV.id,
            videoTitle = activeV.title,
            positionSec = YouTubeRoomPlaybackHolder.currentPositionSec,
            isPlaying = nextPlay
        )
    }

    fun resyncRoomNow() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val activeV = YouTubeRoomPlaybackHolder.currentVideo
        if (hasPlaybackPermission && !isStealthMode) {
            if (activeV.id.isBlank()) {
                Toast.makeText(context, "ابحث عن فيديو أولاً لبدء المشاهدة", Toast.LENGTH_SHORT).show()
                return
            }
            syncSocket.sendHostSyncEvent(
                action = YouTubeSyncAction.SNAPSHOT,
                videoId = activeV.id,
                videoTitle = activeV.title,
                positionSec = YouTubeRoomPlaybackHolder.currentPositionSec,
                isPlaying = YouTubeRoomPlaybackHolder.isPlaying
            )
            syncSocket.broadcastVideoAudioShareState(YouTubeRoomPlaybackHolder.shareVideoAudioEnabled)
            Toast.makeText(context, "تم إرسال نبضة مزامنة لجميع الأعضاء ⚡", Toast.LENGTH_SHORT).show()
        } else {
            syncSocket.sendSyncPing()
            syncSocket.requestCurrentState(allowStealth = isStealthMode)
            Toast.makeText(context, "جاري المزامنة مع المضيف... ⚡", Toast.LENGTH_SHORT).show()
        }
    }

    // Helper to extract video ID from direct YouTube URLs or clean strings
    fun extractYouTubeVideoId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.length == 11 && trimmed.matches(Regex("[a-zA-Z0-9_-]{11}"))) {
            return trimmed
        }
        val pattern = Regex("""(?:youtu\.be/|youtube\.com/(?:watch\?v=|embed/|v/|shorts/))([a-zA-Z0-9_-]{11})""")
        return pattern.find(trimmed)?.groupValues?.get(1)
    }

    // Direct, Instant Video Change that IMMEDIATELY broadcasts V2 event and plays locally
    fun playSelectedVideo(video: YouTubeVideoItem) {
        if (!hasPlaybackPermission) {
            syncSocket.requestVideoChange(video.id, video.title)
            Toast.makeText(context, "تم إرسال طلب تغيير الفيديو للمضيف 📩", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanId = extractYouTubeVideoId(video.id) ?: video.id.trim()
        if (cleanId.isEmpty()) return
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        isSearchModalOpen = false
        isDropdownOpen = false

        hasReceivedMasterState = true
        masterVideoId = cleanId
        masterPositionSec = 0f
        masterUpdatedAtServerMs = System.currentTimeMillis() + serverClockOffsetMs
        masterIsPlaying = true
        masterPlaybackRate = 1f

        // Broadcast immediately in real time before stream resolution finishes to eliminate guest delay
        YouTubeRoomManager.updateRoomVideo(context, roomId, cleanId, video.title, isPlaying = true, positionSec = 0f)
        syncSocket.sendHostSyncEvent(
            action = YouTubeSyncAction.CHANGE_VIDEO,
            videoId = cleanId,
            videoTitle = video.title,
            positionSec = 0f,
            isPlaying = true
        )

        YouTubeRoomPlaybackHolder.selectAndLoadVideo(
            context = context,
            roomId = roomId,
            video = video.copy(id = cleanId),
            autoPlay = true,
            seekSec = 0f
        ) { resolvedDirect ->
            if (!resolvedDirect) {
                syncSocket.broadcastVideoAudioShareState(false)
            } else {
                syncSocket.broadcastVideoAudioShareState(YouTubeRoomPlaybackHolder.shareVideoAudioEnabled)
            }
        }

        Toast.makeText(context, "جاري تشغيل: ${video.title.take(35)}... 🎬", Toast.LENGTH_SHORT).show()
    }

    // Live search suggestions (strictly for Host, App Owner, or Room Moderator)
    LaunchedEffect(searchQuery, canUseRoomSearch) {
        if (!canUseRoomSearch) {
            liveSearchSuggestions.clear()
            return@LaunchedEffect
        }
        val q = searchQuery.trim()
        if (q.length >= 2) {
            delay(200)
            try {
                val live = YouTubeSearchEngine.getLiveSuggestions(q)
                liveSearchSuggestions.clear()
                if (live.isNotEmpty()) {
                    liveSearchSuggestions.addAll(live.take(8))
                }
            } catch (_: Exception) {}
        } else {
            liveSearchSuggestions.clear()
        }
    }

    fun executeSearch(query: String) {
        if (!canUseRoomSearch) return
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val cleanQuery = query.trim()
        searchQuery = cleanQuery
        isDropdownOpen = false
        activeSubTab = YouTubeRoomSubTab.PLAYER

        if (cleanQuery.isNotEmpty()) {
            val directId = extractYouTubeVideoId(cleanQuery)
            if (directId != null) {
                val directItem = YouTubeVideoItem(
                    id = directId,
                    title = "فيديو يوتيوب مخصص",
                    channelTitle = "رابط مباشر",
                    duration = "مباشر",
                    viewCount = "مباشر",
                    publishedTime = "الآن",
                    thumbnailUrl = "https://img.youtube.com/vi/$directId/hqdefault.jpg"
                )
                videoCatalog.removeAll { it.id == directId }
                videoCatalog.add(0, directItem)
                playSelectedVideo(directItem)
                return
            }

            coroutineScope.launch {
                isSearchingRealYouTube = true
                try {
                    val realVideos = YouTubeSearchEngine.searchRealYouTube(cleanQuery)
                    realSearchResults.clear()
                    if (realVideos.isNotEmpty()) {
                        realSearchResults.addAll(realVideos)
                        realVideos.reversed().forEach { rv ->
                            videoCatalog.removeAll { it.id == rv.id }
                            videoCatalog.add(0, rv)
                        }
                    }
                } catch (_: Exception) {}
                isSearchingRealYouTube = false
            }
        }
    }

    // Camera box shape converter
    val activeBoxShape = when (cameraBoxShape) {
        CameraBoxShape.ROUNDED -> RoundedCornerShape(16.dp)
        CameraBoxShape.SQUARE -> RoundedCornerShape(4.dp)
        CameraBoxShape.CIRCLE -> CircleShape
    }

    // System phone Back button / gesture handling
    BackHandler {
        when {
            isFullscreenPlay -> {
                YouTubeRoomPlaybackHolder.markFullscreenTransition()
                isFullscreenPlay = false
            }
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            selectedUserForPermissions != null -> selectedUserForPermissions = null
            isSearchModalOpen -> isSearchModalOpen = false
            isDropdownOpen -> isDropdownOpen = false
            activeSubTab != YouTubeRoomSubTab.PLAYER -> activeSubTab = YouTubeRoomSubTab.PLAYER
            else -> exitRoomCleanly()
        }
    }

    // Full RTL Root Layout
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val isDark = isAppInDarkTheme()
        val roomTokens = appTokens()
        val roomScreenBg = if (roomTokens.isBlueGlass) {
            Color.Transparent
        } else if (isDark) {
            DarkBg
        } else if (AppSettingsManager.bgThemeState.value == "default") {
            Color(0xFFF4F8FD)
        } else {
            getAppScreenBackground()
        }
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == YouTubeRoomSubTab.CHAT
        val playerHeight by animateDpAsState(
            targetValue = if (isPlayerExpanded && !isKeyboardOpen) 286.dp else 212.dp,
            animationSpec = tween(220),
            label = "player_height"
        )

        LaunchedEffect(isKeyboardOpen, activeSubTab) {
            if (isKeyboardOpen && activeSubTab == YouTubeRoomSubTab.CHAT && chatMessages.isNotEmpty()) {
                delay(120)
                try {
                    chatListState.animateScrollToItem(chatMessages.size - 1)
                } catch (_: Throwable) {}
            }
        }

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
                // ====================================================
                // 0. SLIM BORDERLESS HEADER (Room Title + Exit Button only)
                // ====================================================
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
                        color = if (isDark) DarkSurface else Color(0xFFEEF5FF),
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
                // 1. DEDICATED TOP VIDEO PLAYER BOX (GamesRoom-matched Soft Frame + Native/Chrome-UA Playback)
                // ====================================================
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(playerHeight)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)
                        .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isFullscreenPlay) {
                        Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(34.dp))
                    } else if (currentVideo.id.isBlank()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF1E293B)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SmartDisplay,
                                    contentDescription = null,
                                    tint = Color(0xFF60A5FA),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text(
                                text = "بانتظار اختيار فيديو",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                            Text(
                                text = if (canUseRoomSearch) "ابحث عن أي فيديو في الأسفل لبدء المشاهدة مع أصدقائك" else "بانتظار قيام صاحب الغرفة باختيار فيديو...",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF94A3B8),
                                textAlign = TextAlign.Center
                            )
                        }
                    } else if (webViewCrashFallback) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = "توقف مشغل الفيديو مؤقتاً",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                            Button(
                                onClick = { YouTubeRoomPlaybackHolder.webViewCrashFallback = false },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("إعادة تشغيل المشغل", fontFamily = TajawalFontFamily, color = Color.White)
                            }
                        }
                    } else if (!useWebViewFallback && (isResolvingStream || resolvedDirectStream != null)) {
                        // Layer 1: Retained Media3 ExoPlayer + TextureView (zero teardown on background/rotation, supports PCM room broadcast)
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (resolvedDirectStream != null) {
                                AndroidView(
                                    factory = { ctx ->
                                        TextureView(ctx).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            textureViewRefHolder.set(this)
                                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                                    YouTubeRoomPlaybackHolder.onSurfaceTextureAvailable(this@apply, st)
                                                }
                                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                                    YouTubeRoomPlaybackHolder.onSurfaceTextureSizeChanged(this@apply)
                                                }
                                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                    return YouTubeRoomPlaybackHolder.onSurfaceTextureDestroyed(st)
                                                }
                                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                            }
                                            YouTubeRoomPlaybackHolder.attachTextureView(this)
                                        }
                                    },
                                    update = { tv ->
                                        textureViewRefHolder.set(tv)
                                        YouTubeRoomPlaybackHolder.attachTextureView(tv)
                                    },
                                    onRelease = { tv ->
                                        textureViewRefHolder.compareAndSet(tv, null)
                                        YouTubeRoomPlaybackHolder.detachTextureView(tv)
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            if (isResolvingStream || !isMediaPrepared) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.65f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color(0xFF3B82F6),
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Text(
                                            text = "جاري تجهيز البث المباشر...",
                                            fontSize = 11.5.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = Color.White.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }
                        }
                    } else if (!isWebViewMounted) {
                        CircularProgressIndicator(
                            color = Color(0xFF3B82F6),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        val genuineBrowserUa = remember {
                            try {
                                WebSettings.getDefaultUserAgent(context)
                                    .replace("; wv)", ")")
                                    .replace("; wv;", ";")
                            } catch (_: Throwable) {
                                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
                            }
                        }
                        var lastWebViewSyncedVideoId by remember(roomId) { mutableStateOf("") }
                        fun buildNoCookiePlayerHtml(videoId: String, autoPlay: Boolean, volPercent: Int, startSec: Int): String {
                            val cleanId = videoId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16)
                            val ap = if (autoPlay) 1 else 0
                            val v = volPercent.coerceIn(0, 100)
                            val safeStart = startSec.coerceAtLeast(0)
                            return """<!DOCTYPE html>
<html lang="ar"><head><meta charset="utf-8"><meta name="referrer" content="strict-origin-when-cross-origin"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;box-sizing:border-box}html,body,#wrap,#player,iframe,video{position:fixed!important;inset:0!important;width:100%!important;height:100%!important;background:#000!important;border:none!important;overflow:hidden!important;object-fit:cover!important;pointer-events:none!important}.ytp-chrome-top,.ytp-chrome-bottom,.ytp-chrome-controls,.ytp-gradient-top,.ytp-gradient-bottom,.ytp-pause-overlay,.ytp-pause-overlay-container,.ytp-endscreen-content,.ytp-watermark,.ytp-youtube-button,.ytp-title,.ytp-title-text,.ytp-title-channel,.ytp-large-play-button,.ytp-cued-thumbnail-overlay,.ytp-cued-thumbnail-overlay-image,.ytp-paid-content-overlay,.ytp-bezel,.ytp-bezel-text-wrapper,.ytp-spinner,.iv-branding{display:none!important;opacity:0!important;pointer-events:none!important}</style>
</head><body><div id="wrap"><div id="player"></div></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player=null,isPlayerReady=false,hasStartedPlaying=false,isApplyingRemoteState=false,remoteApplyTimer=null,currentVideoId='$cleanId',pendingVideoId=null,pendingSeek=${if (safeStart > 0) safeStart else "null"},pendingPlayState=${if (autoPlay) "true" else "false"},pendingVolume=$v,lastAutoRetryAt=0,autoRetryCount=0,retryTimer=null,resetCounterTimer=null;
function setApplyingRemote(ms){isApplyingRemoteState=true;if(remoteApplyTimer)clearTimeout(remoteApplyTimer);remoteApplyTimer=setTimeout(function(){isApplyingRemoteState=false;},ms||1000);}
window.__setRemoteApplying=setApplyingRemote;
function onYouTubeIframeAPIReady(){
  try{
    var initId=pendingVideoId||currentVideoId;currentVideoId=initId;
    if(!initId)return;
    player=new YT.Player('player',{host:'https://www.youtube-nocookie.com',height:'100%',width:'100%',videoId:initId,playerVars:{autoplay:pendingPlayState?1:0,controls:0,disablekb:1,fs:0,rel:0,modestbranding:1,cc_load_policy:0,showinfo:0,playsinline:1,enablejsapi:1,iv_load_policy:3,start:(pendingSeek!==null&&pendingSeek>0)?Math.floor(pendingSeek):$safeStart,origin:'https://www.youtube-nocookie.com',widget_referrer:'https://www.youtube-nocookie.com'},events:{
      onReady:function(e){isPlayerReady=true;setApplyingRemote(1200);try{e.target.setVolume(pendingVolume);if(pendingVolume>0)e.target.unMute();else e.target.mute();if(pendingVideoId&&pendingVideoId!==initId){e.target.loadVideoById({videoId:pendingVideoId,startSeconds:pendingSeek||0});if(!pendingPlayState)e.target.pauseVideo();pendingVideoId=null;pendingSeek=null;}else{if(pendingSeek!==null&&pendingSeek>0){var curT=0;try{curT=e.target.getCurrentTime()||0;}catch(_){}if(Math.abs(curT-pendingSeek)>=2.5){e.target.seekTo(pendingSeek,true);}pendingSeek=null;}if(!pendingPlayState){e.target.pauseVideo();}else{var pst=-1;try{pst=e.target.getPlayerState();}catch(_){}if(pst!==1&&pst!==3){e.target.playVideo();}}}if(window.AndroidBridge&&window.AndroidBridge.onWebPlayerReady){window.AndroidBridge.onWebPlayerReady();}setTimeout(function(){try{if(pendingPlayState&&player&&isPlayerReady){var st=player.getPlayerState?player.getPlayerState():-1;if(st!==1&&st!==3){setApplyingRemote(1200);player.playVideo();}}}catch(_){}},650);}catch(err){}},
      onStateChange:function(e){
        if(e.data===1){
          hasStartedPlaying=true;
          if(retryTimer){clearTimeout(retryTimer);retryTimer=null;}
          if(!pendingPlayState){try{setApplyingRemote(1100);e.target.pauseVideo();}catch(err){}return;}
          if(resetCounterTimer)clearTimeout(resetCounterTimer);
          resetCounterTimer=setTimeout(function(){if(pendingPlayState&&player&&isPlayerReady&&player.getPlayerState&&player.getPlayerState()===1){autoRetryCount=0;}},3000);
          if(!isApplyingRemoteState&&window.AndroidBridge&&window.AndroidBridge.reportUnbuffered){window.AndroidBridge.reportUnbuffered();}
        }
        if(e.data===2||e.data===5){
          if(resetCounterTimer){clearTimeout(resetCounterTimer);resetCounterTimer=null;}
          if(pendingPlayState&&!isApplyingRemoteState){
            if((Date.now()-lastAutoRetryAt)>=1800){
              if(retryTimer)clearTimeout(retryTimer);
              retryTimer=setTimeout(function(){
                retryTimer=null;
                if(!pendingPlayState||!player||!isPlayerReady||isApplyingRemoteState)return;
                var st=player.getPlayerState?player.getPlayerState():-1;
                if(st===2||st===5||st===-1){lastAutoRetryAt=Date.now();autoRetryCount++;try{setApplyingRemote(1100);player.playVideo();}catch(err){}}
              },450);
            }
          }
        }
        if(window.AndroidBridge&&window.AndroidBridge.reportState)window.AndroidBridge.reportState(e.data);
      },
      onError:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportEmbedError)window.AndroidBridge.reportEmbedError(e&&e.data?e.data:0);}
    }});
    setInterval(function(){try{if(player&&typeof player.getCurrentTime==='function'){var c=player.getCurrentTime()||0,d=player.getDuration()||0,st=(typeof player.getPlayerState==='function')?player.getPlayerState():-1;if(window.AndroidBridge&&window.AndroidBridge.reportTime)window.AndroidBridge.reportTime(c,d,st);}}catch(e){}},350);
  }catch(e){if(window.AndroidBridge&&window.AndroidBridge.reportEmbedError)window.AndroidBridge.reportEmbedError(999);}
}
function playVideo(){pendingPlayState=true;autoRetryCount=0;if(retryTimer){clearTimeout(retryTimer);retryTimer=null;}setApplyingRemote(1100);try{if(player&&isPlayerReady){player.playVideo();}}catch(e){}}
function pauseVideo(){pendingPlayState=false;autoRetryCount=0;if(retryTimer){clearTimeout(retryTimer);retryTimer=null;}if(resetCounterTimer){clearTimeout(resetCounterTimer);resetCounterTimer=null;}setApplyingRemote(1100);try{if(player&&isPlayerReady){player.pauseVideo();}}catch(e){}}
function seekTo(sec){pendingSeek=sec;setApplyingRemote(1400);try{if(player&&isPlayerReady){player.seekTo(sec,true);pendingSeek=null;}}catch(e){}}
function setPlayerVolume(v){pendingVolume=v;try{if(player){player.setVolume(v);if(v<=0)player.mute();else player.unMute();}}catch(e){}}
function loadVideoById(vid,ap,ss){if(!vid)return;hasStartedPlaying=false;autoRetryCount=0;if(retryTimer){clearTimeout(retryTimer);retryTimer=null;}currentVideoId=vid;pendingVideoId=vid;if(typeof ap==='boolean')pendingPlayState=ap;if(typeof ss==='number')pendingSeek=ss;setApplyingRemote(1400);try{if(!player&&typeof YT!=='undefined'&&YT.Player){onYouTubeIframeAPIReady();return;}if(player&&isPlayerReady&&typeof player.loadVideoById==='function'){player.loadVideoById({videoId:vid,startSeconds:ss||0});if(pendingPlayState)player.playVideo();else player.pauseVideo();pendingVideoId=null;pendingSeek=null;}}catch(e){}}
window.__almahalaEmbedLoaded=true;
</script></body></html>"""
                        }
                        fun configureAndAttachWebView(container: FrameLayout, ctx: Context) {
                            try {
                                val wv = YouTubeRoomPlaybackHolder.getOrCreateRetainedWebView(ctx) { newWv ->
                                    newWv.apply {
                                        try {
                                            val cookieMgr = CookieManager.getInstance()
                                            cookieMgr.setAcceptCookie(true)
                                            cookieMgr.setAcceptThirdPartyCookies(this, true)
                                            cookieMgr.setCookie("https://www.youtube.com", "CONSENT=YES+cb; Path=/; Secure; SameSite=None")
                                            cookieMgr.setCookie("https://www.youtube.com", "PREF=hl=ar&gl=IQ; Path=/; Secure; SameSite=None")
                                            cookieMgr.setCookie("https://www.youtube-nocookie.com", "CONSENT=YES+cb; Path=/; Secure; SameSite=None")
                                            cookieMgr.setCookie("https://www.youtube-nocookie.com", "PREF=hl=ar&gl=IQ; Path=/; Secure; SameSite=None")
                                            cookieMgr.flush()
                                        } catch (_: Throwable) {}
                                        layoutParams = FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                        setBackgroundColor(AndroidColor.BLACK)
                                        settings.apply {
                                            userAgentString = genuineBrowserUa
                                            javaScriptEnabled = true
                                            domStorageEnabled = true
                                            databaseEnabled = true
                                            mediaPlaybackRequiresUserGesture = false
                                            javaScriptCanOpenWindowsAutomatically = false
                                            setSupportMultipleWindows(false)
                                            loadWithOverviewMode = true
                                            useWideViewPort = true
                                            allowContentAccess = true
                                            allowFileAccess = true
                                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                            cacheMode = WebSettings.LOAD_DEFAULT
                                        }
                                        webChromeClient = object : WebChromeClient() {
                                            override fun getDefaultVideoPoster(): Bitmap {
                                                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                                                    eraseColor(AndroidColor.TRANSPARENT)
                                                }
                                            }
                                            override fun onPermissionRequest(request: PermissionRequest?) {
                                                if (request == null) return
                                                val res = request.resources ?: emptyArray()
                                                val needsAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                                val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                                                val hasAudio = !needsAudio || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                                val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                                Log.d("YouTubeRoomScreen", "[ANDROID-PERM] WebChromeClient.onPermissionRequest res=${res.joinToString()} granted=${hasAudio && hasVideo}")
                                                if (hasAudio && hasVideo) {
                                                    request.grant(res)
                                                } else {
                                                    request.deny()
                                                }
                                            }
                                        }
                                        var fallbackWatchVideoId = ""
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                val rawUrl = request?.url?.toString() ?: return true
                                                val urlStr = rawUrl.lowercase()
                                                if (urlStr.startsWith("https://accounts.google.com") ||
                                                    urlStr.startsWith("https://accounts.youtube.com") ||
                                                    urlStr.startsWith("https://myaccount.google.com") ||
                                                    urlStr.contains("/servicelogin") ||
                                                    urlStr.startsWith("https://www.youtube.com/signin") ||
                                                    urlStr.startsWith("https://m.youtube.com/signin")
                                                ) {
                                                    return true
                                                }
                                                val isAllowedUrl = urlStr.startsWith("https://www.youtube-nocookie.com") ||
                                                    urlStr.startsWith("https://www.youtube.com/embed/") ||
                                                    urlStr.startsWith("https://youtube.com/embed/") ||
                                                    urlStr.startsWith("https://m.youtube.com/watch") ||
                                                    urlStr.startsWith("https://www.youtube.com/watch") ||
                                                    urlStr == "about:blank"
                                                return !isAllowedUrl
                                            }
                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                try { CookieManager.getInstance().flush() } catch (_: Throwable) {}
                                                val lower = url?.lowercase() ?: ""
                                                if (lower.contains("m.youtube.com/watch") || lower.contains("youtube.com/watch")) {
                                                    val liveTargetSec = if (!currentIsHost && hasReceivedMasterState) {
                                                        computeExpectedMasterTime()
                                                    } else {
                                                        maxOf(YouTubeRoomPlaybackHolder.pendingSeekSec, YouTubeRoomPlaybackHolder.currentPositionSec)
                                                    }
                                                    val syncSeekOnWatch = liveTargetSec.toInt().coerceAtLeast(0)
                                                    val effectiveWantPlay = if (!currentIsHost && hasReceivedMasterState) masterIsPlaying else YouTubeRoomPlaybackHolder.isPlaying
                                                    val initialWantPlay = if (effectiveWantPlay) "true" else "false"
                                                    val initialVolPct = (YouTubeRoomPlaybackHolder.getEffectiveLocalVolume() * 100f).toInt().coerceIn(0, 100)
                                                    val watchShimJs = """
                                                        (function(){
                                                          try {
                                                            window.__almahalaWantPlay = $initialWantPlay;
                                                            window.__almahalaTargetVolPct = $initialVolPct;
                                                            window.__almahalaTargetInitSec = $syncSeekOnWatch;
                                                            window.__almahalaRecoveryCount = 0;
                                                            window.__almahalaLastRecoveryAt = 0;
                                                            window.__almahalaApplyingRemote = false;
                                                            window.__setRemoteApplying = function(ms){
                                                              window.__almahalaApplyingRemote = true;
                                                              if (window.__almahalaRemoteTimer) clearTimeout(window.__almahalaRemoteTimer);
                                                              window.__almahalaRemoteTimer = setTimeout(function(){ window.__almahalaApplyingRemote = false; }, ms || 1000);
                                                            };
                                                            if (window.__almahalaPauseRetryTimer) {
                                                              clearTimeout(window.__almahalaPauseRetryTimer);
                                                              window.__almahalaPauseRetryTimer = null;
                                                            }
                                                            var s = document.getElementById('almahala-yt-shim') || document.createElement('style');
                                                            s.id = 'almahala-yt-shim';
                                                            s.textContent = [
                                                              'html,body{background:#000!important;margin:0!important;padding:0!important;overflow:hidden!important;height:100%!important;width:100%!important}',
                                                              'ytm-mobile-topbar-renderer,ytm-mealbar-promo-renderer,ytm-consent-bump-v2-renderer,.mobile-topbar-header,#header-bar,ytm-watch-metadata,ytm-watch-below-the-player,ytm-item-section-renderer,ytm-slim-video-information-renderer,ytm-companion-slot-renderer,ytm-promoted-sparkles-web-renderer,#related,#comments,.player-controls-background,.player-controls-top,.player-controls-middle,.player-controls-bottom,.player-controls-content,ytm-player-controls,.ytm-player-controls-overlay,.ytp-chrome-top,.ytp-chrome-bottom,.ytp-gradient-top,.ytp-gradient-bottom,.ytp-show-cards-title,.ytp-pause-overlay,.ytp-pause-overlay-container,.ytp-endscreen-content,ytm-endscreen-renderer,.ytp-ce-element,.ytp-watermark,.ytp-youtube-button,.ytp-watch-later-button,.ytp-share-button,.ytp-large-play-button,.ytp-cued-thumbnail-overlay,.ytp-bezel,.ytp-bezel-text-wrapper,.ytp-spinner,.ytp-title,.ytp-title-text,.iv-branding,[class*="engagement-panel"],ytm-single-column-watch-next-results-renderer > :not(.player-container){display:none!important;opacity:0!important;pointer-events:none!important}',
                                                              '#player-container-id,.player-container,#movie_player,.html5-video-player,video{position:fixed!important;inset:0!important;top:0!important;left:0!important;width:100%!important;height:100%!important;max-height:100%!important;z-index:9999!important;background:#000!important;object-fit:cover!important;pointer-events:none!important}'
                                                            ].join('');
                                                            if (!s.parentNode) document.head.appendChild(s);
                                                            function getV(){ return document.querySelector('video'); }
                                                            function getMP(){
                                                              var mp = document.getElementById('movie_player');
                                                              return (mp && typeof mp.getPlayerState === 'function') ? mp : null;
                                                            }
                                                            function isAdActive(mp){
                                                              if (!mp) return false;
                                                              try {
                                                                if (mp.classList && mp.classList.contains('ad-showing')) return true;
                                                                if (typeof mp.getAdState === 'function' && mp.getAdState() === 1) return true;
                                                              } catch(e){}
                                                              return false;
                                                            }
                                                            function applyVol(pct){
                                                              var mp = getMP();
                                                              if (mp) {
                                                                try {
                                                                  if (typeof mp.setVolume === 'function') mp.setVolume(pct);
                                                                  if (pct <= 0 && typeof mp.mute === 'function') mp.mute();
                                                                  else if (pct > 0 && typeof mp.unMute === 'function') mp.unMute();
                                                                } catch(e){}
                                                              }
                                                              var v = getV();
                                                              if (v) {
                                                                v.volume = Math.max(0, Math.min(1, pct/100));
                                                                v.muted = (pct <= 0);
                                                              }
                                                            }
                                                            window.playVideo = function(){
                                                              window.__almahalaWantPlay = true;
                                                              window.__almahalaRecoveryCount = 0;
                                                              window.__setRemoteApplying(1100);
                                                              if (window.__almahalaPauseRetryTimer) {
                                                                clearTimeout(window.__almahalaPauseRetryTimer);
                                                                window.__almahalaPauseRetryTimer = null;
                                                              }
                                                              var pct = typeof window.__almahalaTargetVolPct==='number' ? window.__almahalaTargetVolPct : 100;
                                                              applyVol(pct);
                                                              var mp = getMP();
                                                              if (mp && typeof mp.playVideo === 'function') {
                                                                try { mp.playVideo(); } catch(e){}
                                                              }
                                                              var v=getV();
                                                              if(v && v.paused){
                                                                v.play().catch(function(){});
                                                              }
                                                            };
                                                            window.pauseVideo = function(){
                                                              window.__almahalaWantPlay = false;
                                                              window.__almahalaRecoveryCount = 0;
                                                              window.__setRemoteApplying(1100);
                                                              if (window.__almahalaPauseRetryTimer) {
                                                                clearTimeout(window.__almahalaPauseRetryTimer);
                                                                window.__almahalaPauseRetryTimer = null;
                                                              }
                                                              var mp = getMP();
                                                              if (mp && typeof mp.pauseVideo === 'function') {
                                                                try { mp.pauseVideo(); } catch(e){}
                                                              }
                                                              var v=getV();
                                                              if(v && !v.paused) v.pause();
                                                            };
                                                            window.seekTo = function(sec){
                                                              window.__setRemoteApplying(1400);
                                                              var mp = getMP();
                                                              if (mp && typeof mp.seekTo === 'function' && !isAdActive(mp)) {
                                                                try { mp.seekTo(sec, true); return; } catch(e){}
                                                              }
                                                              var v=getV();
                                                              if(v && isFinite(sec)) v.currentTime=sec;
                                                            };
                                                            window.setPlayerVolume = function(pct){
                                                              window.__almahalaTargetVolPct = pct;
                                                              applyVol(pct);
                                                            };
                                                            window.loadVideoById = function(vid, ap, ss){
                                                              if(typeof ap === 'boolean') window.__almahalaWantPlay = ap;
                                                              if(typeof ss === 'number') window.__almahalaTargetInitSec = ss;
                                                              window.__almahalaRecoveryCount = 0;
                                                              window.__setRemoteApplying(1400);
                                                              if(vid && !location.href.includes(vid)) location.replace('https://m.youtube.com/watch?v='+encodeURIComponent(vid)+'&app=m');
                                                            };
                                                            function bindWatchVideoEvents(v){
                                                              if(!v || v.__almahalaBound) return;
                                                              v.__almahalaBound = true;
                                                              v.__almahalaHasPlayedOnce = false;
                                                              v.addEventListener('play', function(){
                                                                v.__almahalaHasPlayedOnce = true;
                                                                if (window.__almahalaPauseRetryTimer) {
                                                                  clearTimeout(window.__almahalaPauseRetryTimer);
                                                                  window.__almahalaPauseRetryTimer = null;
                                                                }
                                                                if(!window.__almahalaWantPlay){
                                                                  window.__setRemoteApplying(1000);
                                                                  try{
                                                                    var mp = getMP();
                                                                    if (mp && typeof mp.pauseVideo === 'function') mp.pauseVideo();
                                                                    v.pause();
                                                                  }catch(e){}
                                                                  return;
                                                                }
                                                                if(window.__almahalaResetTimer) clearTimeout(window.__almahalaResetTimer);
                                                                window.__almahalaResetTimer = setTimeout(function(){
                                                                  var cur = getV();
                                                                  if(cur && !cur.paused && window.__almahalaWantPlay) {
                                                                    window.__almahalaRecoveryCount = 0;
                                                                  }
                                                                }, 3000);
                                                                if(!window.__almahalaApplyingRemote && window.AndroidBridge && window.AndroidBridge.reportState) window.AndroidBridge.reportState(1);
                                                              });
                                                              v.addEventListener('playing', function(){
                                                                if(!window.__almahalaApplyingRemote && window.AndroidBridge && window.AndroidBridge.reportUnbuffered) window.AndroidBridge.reportUnbuffered();
                                                              });
                                                              v.addEventListener('pause', function(){
                                                                if(window.__almahalaResetTimer){
                                                                  clearTimeout(window.__almahalaResetTimer);
                                                                  window.__almahalaResetTimer = null;
                                                                }
                                                                if(window.__almahalaApplyingRemote) return;
                                                                if(window.__almahalaWantPlay && !v.seeking && !v.ended){
                                                                  var mp = getMP();
                                                                  var mpState = (mp && typeof mp.getPlayerState === 'function') ? mp.getPlayerState() : -1;
                                                                  if (mpState === 3) return;
                                                                  var now = Date.now();
                                                                  if ((now - (window.__almahalaLastRecoveryAt || 0)) >= 1800) {
                                                                    window.__almahalaLastRecoveryAt = now;
                                                                    window.__almahalaRecoveryCount = (window.__almahalaRecoveryCount || 0) + 1;
                                                                    if (window.__almahalaPauseRetryTimer) clearTimeout(window.__almahalaPauseRetryTimer);
                                                                    window.__almahalaPauseRetryTimer = setTimeout(function(){
                                                                      if(window.__almahalaWantPlay && !window.__almahalaApplyingRemote){
                                                                        var cur = getV();
                                                                        var m = getMP();
                                                                        var mst = (m && typeof m.getPlayerState === 'function') ? m.getPlayerState() : -1;
                                                                        if (mst === 3 || (cur && cur.seeking)) return;
                                                                        if (cur && cur.paused) {
                                                                          window.__setRemoteApplying(1200);
                                                                          if (m && typeof m.playVideo === 'function') { try { m.playVideo(); } catch(e){} }
                                                                          if (cur.paused) cur.play().catch(function(){});
                                                                        }
                                                                      }
                                                                    }, 420);
                                                                  }
                                                                  return;
                                                                }
                                                                if(v.__almahalaHasPlayedOnce && !v.seeking && !v.ended && v.readyState >= 2 && window.AndroidBridge && window.AndroidBridge.reportState){
                                                                  window.AndroidBridge.reportState(2);
                                                                }
                                                              });
                                                            }
                                                            window.__almahalaInitialEnforced = false;
                                                            if(!window.__almahalaTimer){
                                                              window.__almahalaTimer = setInterval(function(){
                                                                var v = getV();
                                                                var mp = getMP();
                                                                if(v){
                                                                  bindWatchVideoEvents(v);
                                                                  var tSec = window.__almahalaTargetInitSec || 0;
                                                                  if(tSec > 1 && v.readyState >= 1 && !isAdActive(mp)){
                                                                    var curPos = (mp && typeof mp.getCurrentTime === 'function') ? (mp.getCurrentTime()||0) : (v.currentTime||0);
                                                                    if(Math.abs(curPos - tSec) >= 2.5){
                                                                      window.__setRemoteApplying(1400);
                                                                      if(mp && typeof mp.seekTo === 'function') mp.seekTo(tSec, true);
                                                                      else v.currentTime = tSec;
                                                                    }
                                                                    window.__almahalaTargetInitSec = 0;
                                                                  }
                                                                  if (!window.__almahalaInitialEnforced && v.readyState >= 1 && !isAdActive(mp)) {
                                                                    if (!window.__almahalaNotifiedReady && window.AndroidBridge && window.AndroidBridge.onWebPlayerReady) {
                                                                      window.__almahalaNotifiedReady = true;
                                                                      window.AndroidBridge.onWebPlayerReady();
                                                                    }
                                                                    if (window.__almahalaWantPlay) {
                                                                      if (!v.seeking) {
                                                                        window.__almahalaInitialEnforced = true;
                                                                        if (v.paused) window.playVideo();
                                                                      }
                                                                    } else {
                                                                      window.__almahalaInitialEnforced = true;
                                                                      if (!v.paused) window.pauseVideo();
                                                                    }
                                                                  } else if (window.__almahalaWantPlay && v.paused && !v.seeking && !v.ended && v.readyState >= 2 && !window.__almahalaApplyingRemote && !isAdActive(mp)) {
                                                                    var nowTick = Date.now();
                                                                    if ((nowTick - (window.__almahalaLastRecoveryAt || 0)) >= 1800) {
                                                                      window.__almahalaLastRecoveryAt = nowTick;
                                                                      window.__almahalaRecoveryCount = (window.__almahalaRecoveryCount || 0) + 1;
                                                                      window.playVideo();
                                                                    }
                                                                  }
                                                                  if(window.AndroidBridge && window.AndroidBridge.reportTime && !isAdActive(mp)){
                                                                    var c = (mp && typeof mp.getCurrentTime === 'function') ? (mp.getCurrentTime()||0) : (v.currentTime||0);
                                                                    var d = (mp && typeof mp.getDuration === 'function') ? (mp.getDuration()||0) : (v.duration||0);
                                                                    var st = (mp && typeof mp.getPlayerState === 'function') ? mp.getPlayerState() : (v.paused ? (v.readyState < 2 ? 3 : 2) : 1);
                                                                    window.AndroidBridge.reportTime(c, (d > 0 && isFinite(d)) ? d : 0, st);
                                                                  }
                                                                }
                                                              }, 350);
                                                            }
                                                            var v = getV();
                                                            if(v){
                                                              bindWatchVideoEvents(v);
                                                              if (!window.__almahalaNotifiedReady && window.AndroidBridge && window.AndroidBridge.onWebPlayerReady) {
                                                                window.__almahalaNotifiedReady = true;
                                                                window.AndroidBridge.onWebPlayerReady();
                                                              }
                                                              window.__almahalaInitialEnforced = true;
                                                              if(window.__almahalaWantPlay){ window.playVideo(); } else { window.pauseVideo(); }
                                                            }
                                                          } catch(e){}
                                                        })();
                                                    """.trimIndent()
                                                    view?.evaluateJavascript(watchShimJs, null)
                                                }
                                            }
                                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                                if (view != null) {
                                                    webViewRefHolder.compareAndSet(view, null)
                                                }
                                                YouTubeRoomPlaybackHolder.webViewCrashFallback = true
                                                return true
                                            }
                                        }
                                        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                                        addJavascriptInterface(
                                            object {
                                                @JavascriptInterface
                                                fun onWebPlayerReady() {
                                                    mainHandler.post {
                                                        if (!isRoomDisposed) {
                                                            YouTubeRoomPlaybackHolder.onWebViewPlayerReady()
                                                        }
                                                    }
                                                }

                                                @JavascriptInterface
                                                fun reportTime(curr: Float, dur: Float) {
                                                    mainHandler.post {
                                                        YouTubeRoomPlaybackHolder.updateWebViewReportedTime(curr, dur)
                                                    }
                                                }

                                                @JavascriptInterface
                                                fun reportTime(curr: Float, dur: Float, state: Int) {
                                                    mainHandler.post {
                                                        YouTubeRoomPlaybackHolder.updateWebViewReportedTime(curr, dur, state)
                                                    }
                                                }

                                                @JavascriptInterface
                                                fun reportState(state: Int) {
                                                    mainHandler.post {
                                                        if (isRoomDisposed) return@post
                                                        YouTubeRoomPlaybackHolder.updateWebViewActualState(state)
                                                        if (YouTubeRoomPlaybackHolder.isApplyingRemoteState) return@post
                                                        if (state == 1) {
                                                            hasWebViewPlayedForCurrentVideo = true
                                                            if (!YouTubeRoomPlaybackHolder.isPlaying) {
                                                                val nowMs = System.currentTimeMillis()
                                                                if (nowMs - lastWebViewAutoEnforceAtMs >= 750L && webViewRecoveryAttempts < 4) {
                                                                    lastWebViewAutoEnforceAtMs = nowMs
                                                                    webViewRecoveryAttempts++
                                                                    YouTubeRoomPlaybackHolder.applyRemoteState {
                                                                        safeEvaluateJs("if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1100); } if (typeof pauseVideo === 'function') { pauseVideo(); }")
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }

                                                @JavascriptInterface
                                                fun reportUnbuffered() {
                                                    mainHandler.post {
                                                        if (isRoomDisposed || YouTubeRoomPlaybackHolder.isApplyingRemoteState) return@post
                                                        YouTubeRoomPlaybackHolder.onPlayerReadyOrUnbuffered?.invoke()
                                                    }
                                                }

                                                @JavascriptInterface
                                                fun reportEmbedError(code: Int) {
                                                    mainHandler.post {
                                                        val activeId = YouTubeRoomPlaybackHolder.currentVideo.id.trim()
                                                        if (activeId.isNotBlank() && fallbackWatchVideoId != activeId) {
                                                            fallbackWatchVideoId = activeId
                                                            loadUrl("https://m.youtube.com/watch?v=${Uri.encode(activeId)}&app=m")
                                                        }
                                                    }
                                                }
                                            },
                                            "AndroidBridge"
                                        )

                                        val initialId = YouTubeRoomPlaybackHolder.currentVideo.id.trim()
                                        lastWebViewSyncedVideoId = initialId
                                        val initialVolPercent = (YouTubeRoomPlaybackHolder.getEffectiveLocalVolume() * 100f).toInt()
                                        val liveInitSec = if (!currentIsHost && hasReceivedMasterState) {
                                            computeExpectedMasterTime()
                                        } else {
                                            maxOf(YouTubeRoomPlaybackHolder.pendingSeekSec, YouTubeRoomPlaybackHolder.currentPositionSec)
                                        }
                                        val initialStartSec = liveInitSec.toInt().coerceAtLeast(0)
                                        val initialAutoPlay = if (!currentIsHost && hasReceivedMasterState) masterIsPlaying else YouTubeRoomPlaybackHolder.isPlaying
                                        loadDataWithBaseURL(
                                            "https://www.youtube-nocookie.com",
                                            buildNoCookiePlayerHtml(initialId, initialAutoPlay, initialVolPercent, initialStartSec),
                                            "text/html",
                                            "utf-8",
                                            "https://www.youtube-nocookie.com"
                                        )
                                    }
                                }
                                webViewRefHolder.set(wv)
                                container.removeAllViews()
                                container.addView(wv)
                            } catch (_: Throwable) {}
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidView(
                                factory = { ctx ->
                                    FrameLayout(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setBackgroundColor(AndroidColor.BLACK)
                                        configureAndAttachWebView(this, ctx)
                                    }
                                },
                                update = { container ->
                                    if (!isRoomDisposed) {
                                        val child = container.getChildAt(0) as? WebView
                                        if (child == null || child.tag == "wv_destroyed") {
                                            configureAndAttachWebView(container, container.context)
                                        } else {
                                            webViewRefHolder.set(child)
                                            val latestVid = currentVideo.id.trim()
                                            if (latestVid.isNotBlank() && lastWebViewSyncedVideoId != latestVid) {
                                                val seekSec = (if (!currentIsHost && hasReceivedMasterState) computeExpectedMasterTime() else maxOf(YouTubeRoomPlaybackHolder.pendingSeekSec, YouTubeRoomPlaybackHolder.currentPositionSec)).toInt().coerceAtLeast(0)
                                                val wantPlay = if (!currentIsHost && hasReceivedMasterState) masterIsPlaying else YouTubeRoomPlaybackHolder.isPlaying
                                                val safeVid = latestVid.replace("'", "")
                                                child.evaluateJavascript(
                                                    "(function(){if(typeof loadVideoById==='function'){if(typeof window.__setRemoteApplying==='function'){window.__setRemoteApplying(1400);}loadVideoById('$safeVid',$wantPlay,$seekSec);return 'OK';}return 'WAIT';})()"
                                                ) { res ->
                                                    if (res != null && res.contains("OK")) {
                                                        lastWebViewSyncedVideoId = latestVid
                                                        hasWebViewPlayedForCurrentVideo = false
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                onRelease = { container ->
                                    val wv = container.getChildAt(0) as? WebView
                                    if (wv != null) {
                                        webViewRefHolder.compareAndSet(wv, null)
                                        YouTubeRoomPlaybackHolder.detachRetainedWebView(wv, container)
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // Strict Passive Touch-Shield Overlay: blocks ALL direct touches/clicks on video surface
                    // Play/Pause/Seek controls are exclusively available in the Room Settings tab
                    if (!isFullscreenPlay && currentVideo.id.isNotBlank() && !webViewCrashFallback) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                        )
                    }
                }

                if (!isKeyboardOpen) {
                    Spacer(modifier = Modifier.height(5.dp))
                    val isLocalVolMuted = videoVolume <= 0.01f
                    SharedMediaPortraitQuickBar(
                        isPlaying = isPlaying,
                        isMuted = isLocalVolMuted,
                        isExpanded = isPlayerExpanded,
                        isDark = isDark,
                        onFullscreenClick = {
                            YouTubeRoomPlaybackHolder.markFullscreenTransition()
                            isFullscreenPlay = true
                        },
                        onTogglePlayPause = if (hasPlaybackPermission) ({ togglePlayback() }) else null,
                        onToggleMute = {
                            YouTubeRoomPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                        },
                        onToggleExpand = { isPlayerExpanded = !isPlayerExpanded }
                    )
                }

                // ====================================================
                // 3. FLOATING MODERN SEGMENTED DOCK (Hidden while keyboard is open)
                // ====================================================
                AnimatedVisibility(visible = !isKeyboardOpen) {
                    Column {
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
                            val activeCameraCount = roomUsers.count { it.hasCameraActive }
                            val anySpeaking = isIntercomTalking || roomUsers.any { it.isSpeaking }
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.PlayCircle,
                                        label = "المقاطع",
                                        isActive = activeSubTab == YouTubeRoomSubTab.PLAYER,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.PLAYER }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.ChatBubbleOutline,
                                        label = "الدردشة",
                                        isActive = activeSubTab == YouTubeRoomSubTab.CHAT,
                                        badgeCount = unreadChatCount,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.CHAT }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.Videocam,
                                        label = "الكاميرات",
                                        isActive = activeSubTab == YouTubeRoomSubTab.CAMERAS,
                                        badgeCount = activeCameraCount,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.CAMERAS }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.RecordVoiceOver,
                                        label = "الصوت",
                                        isActive = activeSubTab == YouTubeRoomSubTab.INTERCOM,
                                        showLiveDot = anySpeaking,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.INTERCOM }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.PeopleOutline,
                                        label = "الأعضاء",
                                        isActive = activeSubTab == YouTubeRoomSubTab.USERS,
                                        badgeCount = roomUsers.size,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.USERS }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.Settings,
                                        label = "الضبط",
                                        isActive = activeSubTab == YouTubeRoomSubTab.SETTINGS,
                                        isDark = isDark,
                                        onClick = { activeSubTab = YouTubeRoomSubTab.SETTINGS }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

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
                        // 4A. PLAYER SUB-VIEW (Modern Search Bar, Capsule Topics & Cinema Cards)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.PLAYER -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (canUseRoomSearch) {
                                    // Modern Sleek Search Bar (visible ONLY to Host, App Owner, or Room Moderator)
                                    val searchTok = appTokens()
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = searchTok.pillBg,
                                        border = BorderStroke(1.dp, searchTok.border),
                                        shadowElevation = 1.5.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .background(
                                                        searchTok.primarySoft,
                                                        CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Search,
                                                    contentDescription = null,
                                                    tint = searchTok.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }

                                            BasicTextField(
                                                value = searchQuery,
                                                onValueChange = { searchQuery = it },
                                                singleLine = true,
                                                textStyle = TextStyle(
                                                    fontSize = 12.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = searchTok.textPrimary,
                                                    fontWeight = FontWeight.Medium
                                                ),
                                                cursorBrush = SolidColor(searchTok.primary),
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                keyboardActions = KeyboardActions(onSearch = { executeSearch(searchQuery) }),
                                                modifier = Modifier.weight(1f),
                                                decorationBox = { innerTextField ->
                                                    if (searchQuery.isEmpty()) {
                                                        Text(
                                                            text = "ابحث عن أي فيديو في يوتيوب...",
                                                            fontSize = 12.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = searchTok.textSecondary
                                                        )
                                                    }
                                                    innerTextField()
                                                }
                                            )

                                            if (searchQuery.isNotEmpty()) {
                                                IconButton(
                                                    onClick = { searchQuery = "" },
                                                    modifier = Modifier.size(24.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "مسح",
                                                        tint = searchTok.textSecondary,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }

                                            // Modern Gradient Search Capsule
                                            Surface(
                                                onClick = { executeSearch(searchQuery) },
                                                shape = RoundedCornerShape(50),
                                                color = Color.Transparent,
                                                shadowElevation = 2.dp,
                                                modifier = Modifier.height(33.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .background(
                                                            Brush.horizontalGradient(
                                                                listOf(searchTok.primaryLight, searchTok.primaryDark)
                                                            ),
                                                            RoundedCornerShape(50)
                                                        )
                                                        .padding(horizontal = 14.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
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

                                    // Live Suggestions Chips (only while authorized user is typing)
                                    if (liveSearchSuggestions.isNotEmpty()) {
                                        LazyRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            items(liveSearchSuggestions) { suggestion ->
                                                Surface(
                                                    onClick = { executeSearch(suggestion) },
                                                    shape = RoundedCornerShape(50),
                                                    color = if (isDark) Color(0xFF1E293B) else Color(0xFFEFF6FF),
                                                    border = BorderStroke(0.5.dp, if (isDark) DarkBorder else Color(0xFFBFDBFE))
                                                ) {
                                                    Text(
                                                        text = suggestion,
                                                        fontSize = 10.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Search Loading Indicator
                                    if (isSearchingRealYouTube) {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .clip(RoundedCornerShape(2.dp)),
                                            color = Color(0xFF2563EB),
                                            trackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
                                        )
                                    }
                                }

                                if (videoCatalog.isEmpty() && (!isSearchingRealYouTube || !canUseRoomSearch)) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState()),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(54.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isDark) DarkSurface else Color(0xFFEFF6FF))
                                                    .border(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (canUseRoomSearch) Icons.Default.Search else Icons.Default.SmartDisplay,
                                                    contentDescription = null,
                                                    tint = Color(0xFF2563EB),
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                            Text(
                                                text = if (canUseRoomSearch) "بانتظار البحث عن فيديو" else "بانتظار تشغيل الفيديو",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                textAlign = TextAlign.Center
                                            )
                                            Text(
                                                text = if (canUseRoomSearch) "اكتب اسم الفيديو أو الصق رابط يوتيوب في شريط البحث أعلاه للبدء" else "سيظهر الفيديو هنا فور اختياره من قبل صاحب الغرفة أو المشرف",
                                                fontSize = 12.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                } else {
                                    // Search Results Video Cards
                                    LazyColumn(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                    itemsIndexed(
                                        items = videoCatalog,
                                        key = { index, video -> "${video.id}_$index" }
                                    ) { _, video ->
                                        val isCurrent = video.id == currentVideo.id
                                        Surface(
                                            onClick = { playSelectedVideo(video) },
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (isCurrent) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                                            border = BorderStroke(
                                                if (isCurrent) 1.5.dp else 1.dp,
                                                if (isCurrent) (if (isDark) Color(0xFF3B82F6) else Color(0xFF2563EB)) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                            ),
                                            shadowElevation = if (isCurrent) 2.dp else 0.5.dp,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 96.dp, height = 58.dp)
                                                        .clip(RoundedCornerShape(11.dp))
                                                        .background(Color.Black)
                                                ) {
                                                    AsyncImage(
                                                        model = video.thumbnailUrl,
                                                        contentDescription = video.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                    if (video.duration.isNotBlank()) {
                                                        Box(
                                                            modifier = Modifier
                                                                .align(Alignment.BottomEnd)
                                                                .padding(4.dp)
                                                                .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(5.dp))
                                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                                        ) {
                                                            Text(
                                                                text = video.duration,
                                                                fontSize = 8.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = FontFamily.SansSerif,
                                                                color = Color.White,
                                                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                                            )
                                                        }
                                                    }
                                                }
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = video.title,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 2,
                                                        lineHeight = 15.sp,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = if (isCurrent) (if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                    )
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                    ) {
                                                        Text(
                                                            text = video.channelTitle,
                                                            fontSize = 10.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                            modifier = Modifier.weight(1f, fill = false)
                                                        )
                                                        if (isCurrent) {
                                                            Icon(
                                                                imageVector = Icons.Default.Equalizer,
                                                                contentDescription = "مشغل الآن",
                                                                tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                                                modifier = Modifier.size(14.dp)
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

                        // ----------------------------------------------------
                        // 4B. CHAT SUB-VIEW (Keyboard-Safe above IME)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.CHAT -> {
                            Column(
                                modifier = Modifier.fillMaxSize()
                            ) {
                                LazyColumn(
                                    state = chatListState,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    items(chatMessages.distinctBy { it.id }, key = { it.id }) { msg ->
                                        if (msg.sender == "النظام") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 2.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (isDark) Color(0xFF131B2E) else Color(0xFFEEF5FF),
                                                    border = BorderStroke(0.75.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Info,
                                                            contentDescription = null,
                                                            tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                                            modifier = Modifier.size(10.dp)
                                                        )
                                                        Text(
                                                            text = msg.text,
                                                            fontSize = 9.5.sp,
                                                            lineHeight = 12.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF1E3A8A),
                                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 3.dp, vertical = 1.dp),
                                                // In RTL: Arrangement.Start is RIGHT (Current user), Arrangement.End is LEFT (Other users)
                                                horizontalArrangement = if (msg.isMe) Arrangement.Start else Arrangement.End
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(
                                                        topStart = 10.dp,
                                                        topEnd = 10.dp,
                                                        bottomStart = if (msg.isMe) 10.dp else 2.dp,
                                                        bottomEnd = if (msg.isMe) 2.dp else 10.dp
                                                    ),
                                                    color = if (msg.isMe) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                                    border = BorderStroke(
                                                        width = 0.75.dp,
                                                        color = if (msg.isMe) {
                                                            if (msg.imageUrl != null) Color(0xFF60A5FA).copy(alpha = 0.35f) else Color(0xFF1D4ED8)
                                                        } else {
                                                            if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                                        }
                                                    ),
                                                    shadowElevation = 0.dp,
                                                    modifier = Modifier.widthIn(max = 250.dp)
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(
                                                            horizontal = if (msg.imageUrl != null) 2.dp else 6.dp,
                                                            vertical = if (msg.imageUrl != null) 2.dp else 2.dp
                                                        )
                                                    ) {
                                                        if (!msg.isMe) {
                                                            Text(
                                                                text = msg.sender,
                                                                fontSize = 8.5.sp,
                                                                lineHeight = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                                                fontFamily = TajawalFontFamily,
                                                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                                                modifier = if (msg.imageUrl != null) Modifier.padding(horizontal = 3.dp, vertical = 1.dp) else Modifier
                                                            )
                                                        }
                                                        if (msg.imageUrl != null) {
                                                            AsyncImage(
                                                                model = msg.imageUrl,
                                                                contentDescription = "صورة",
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .heightIn(max = 160.dp)
                                                                    .clip(RoundedCornerShape(8.dp))
                                                            )
                                                            if (msg.text.isNotBlank() && msg.text != "📷 صورة") {
                                                                Text(
                                                                    text = msg.text,
                                                                    fontSize = 11.sp,
                                                                    lineHeight = 13.5.sp,
                                                                    fontFamily = TajawalFontFamily,
                                                                    color = if (msg.isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)),
                                                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                                                )
                                                            }
                                                            Text(
                                                                text = msg.time,
                                                                fontSize = 7.5.sp,
                                                                lineHeight = 9.sp,
                                                                fontFamily = TajawalFontFamily,
                                                                color = if (msg.isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)),
                                                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                                                modifier = Modifier
                                                                    .align(if (msg.isMe) Alignment.Start else Alignment.End)
                                                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                                                            )
                                                        } else if (!msg.audioUrl.isNullOrBlank()) {
                                                            YouTubeRoomVoiceBubble(
                                                                audioUrl = msg.audioUrl,
                                                                durationSec = msg.audioDurationSec,
                                                                isMe = msg.isMe,
                                                                timeStr = msg.time,
                                                                isDark = isDark
                                                            )
                                                        } else {
                                                            Row(
                                                                verticalAlignment = Alignment.Bottom,
                                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                            ) {
                                                                if (msg.text.isNotBlank() && msg.text != "📷 صورة") {
                                                                    Text(
                                                                        text = msg.text,
                                                                        fontSize = 11.sp,
                                                                        lineHeight = 13.5.sp,
                                                                        fontFamily = TajawalFontFamily,
                                                                        color = if (msg.isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)),
                                                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                                                        modifier = Modifier.weight(1f, fill = false)
                                                                    )
                                                                }
                                                                Text(
                                                                    text = msg.time,
                                                                    fontSize = 7.5.sp,
                                                                    lineHeight = 9.sp,
                                                                    fontFamily = TajawalFontFamily,
                                                                    color = if (msg.isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)),
                                                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Quick Emoji Reaction Bar (collapses smoothly while typing)
                                AnimatedVisibility(visible = !isCompactChatTyping) {
                                    val quickReactions = listOf("❤️", "😂", "🔥", "👏", "😮", "👍")
                                    LazyRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, bottom = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items(quickReactions) { emoji ->
                                            val myUser = roomUsers.find { it.id == currentUserId }
                                            val isChatMuted = myUser?.isMutedChat == true
                                            Surface(
                                                onClick = {
                                                    if (isStealthMode) {
                                                        Toast.makeText(context, "وضع التخفي مفعّل: لا يمكنك الكتابة أو التفاعل للظهور للجميع 👻", Toast.LENGTH_SHORT).show()
                                                    } else if (!isChatMuted) {
                                                        chatMessages.add(
                                                            YouTubeChatMessage(
                                                                id = "ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
                                                                sender = currentUserName,
                                                                text = emoji,
                                                                time = "الآن",
                                                                isMe = true
                                                            )
                                                        )
                                                        syncSocket.broadcastChatMessage(emoji)
                                                    }
                                                },
                                                shape = CircleShape,
                                                color = if (isDark) DarkSurface else Color.White,
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE))
                                            ) {
                                                Text(
                                                    text = emoji,
                                                    fontSize = 14.sp,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Integrated Compact Message Input Bar (Always pinned visibly above keyboard)
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    shadowElevation = 2.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val myUser = roomUsers.find { it.id == currentUserId }
                                        val isChatMuted = isStealthMode || (myUser?.isMutedChat == true)

                                        if (isRecordingAudioNote) {
                                            Surface(
                                                onClick = { stopRoomAudioNoteRecording(false) },
                                                shape = CircleShape,
                                                color = Color(0xFFFEE2E2),
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.Delete,
                                                        contentDescription = "إلغاء البصمة",
                                                        tint = Color(0xFFDC2626),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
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
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFFDC2626)
                                                )
                                            }
                                            Surface(
                                                onClick = { stopRoomAudioNoteRecording(true) },
                                                shape = CircleShape,
                                                color = Color(0xFF2563EB),
                                                shadowElevation = 2.dp,
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.Send,
                                                        contentDescription = "إرسال البصمة",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        } else {
                                            // Attach Image button (uploads to Cloudflare R2)
                                            if (isSendingImage) {
                                                Box(
                                                    modifier = Modifier.size(34.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(20.dp),
                                                        strokeWidth = 2.dp,
                                                        color = Color(0xFF2563EB)
                                                    )
                                                }
                                            } else {
                                                Surface(
                                                    onClick = {
                                                        if (isStealthMode) {
                                                            Toast.makeText(context, "وضع التخفي مفعّل: تشاهد بصمت كامل 👻", Toast.LENGTH_SHORT).show()
                                                        } else if (!isChatMuted) {
                                                            imagePickerLauncher.launch("image/*")
                                                        } else {
                                                            Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    shape = CircleShape,
                                                    color = if (isDark) DarkSurfaceVariant else Color(0xFFF1F5F9),
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = Icons.Default.Image,
                                                            contentDescription = "صورة",
                                                            tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            // Voice Note ("بصمة صوتية") button
                                            if (isSendingAudioNote) {
                                                Box(
                                                    modifier = Modifier.size(34.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(20.dp),
                                                        strokeWidth = 2.dp,
                                                        color = Color(0xFF10B981)
                                                    )
                                                }
                                            } else {
                                                Surface(
                                                    onClick = {
                                                        if (isStealthMode) {
                                                            Toast.makeText(context, "وضع التخفي مفعّل: تشاهد بصمت كامل 👻", Toast.LENGTH_SHORT).show()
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
                                                    shape = CircleShape,
                                                    color = if (isDark) DarkSurfaceVariant else Color(0xFFECFDF5),
                                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFA7F3D0)),
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = Icons.Default.GraphicEq,
                                                            contentDescription = "بصمة صوتية",
                                                            tint = Color(0xFF10B981),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            // Intercom / Walkie-Talkie quick button
                                            Surface(
                                                onClick = { toggleIntercomWithPermission() },
                                                shape = CircleShape,
                                                color = if (isIntercomTalking) {
                                                    Color(0xFF10B981)
                                                } else {
                                                    if (isDark) DarkSurfaceVariant else Color(0xFFEFF6FF)
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isIntercomTalking) Color(0xFF059669) else (if (isDark) DarkBorder else Color(0xFFBFDBFE))
                                                ),
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone,
                                                        contentDescription = "صوت",
                                                        tint = if (isIntercomTalking) Color.White else Color(0xFF2563EB),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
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
                                                                YouTubeChatMessage(
                                                                    id = "ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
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

                                            // Sleek Send Button
                                            AnimatedVisibility(visible = chatInputText.trim().isNotEmpty() && !isStealthMode) {
                                                Surface(
                                                    onClick = {
                                                        val text = chatInputText.trim()
                                                        if (text.isNotEmpty() && !isChatMuted && !isStealthMode) {
                                                            chatMessages.add(
                                                                YouTubeChatMessage(
                                                                    id = "ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}",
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
                                                    shape = CircleShape,
                                                    color = Color(0xFF2563EB),
                                                    shadowElevation = 2.dp,
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = Icons.Default.Send,
                                                            contentDescription = "إرسال",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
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
                        // 4C. CAMERAS SUB-VIEW (واجهة الكاميرات الاحترافية مع شريط الصوت العمودي وأزرار التحكم العلوية)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.CAMERAS -> {
                            val myRoomRecord = roomUsers.find { it.id == currentUserId }
                            val isMyVoiceModMuted = myRoomRecord?.isMutedVoice == true
                            val myLiveVoiceLevel = if (isIntercomTalking && !isMyVoiceModMuted) {
                                ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f)
                            } else 0.15f

                            val zegoCamRev = ZegoCallManager.watchPartyStreamRevision
                            val remoteParticipants = roomUsers
                                .filter { !it.id.equals(currentUserId, ignoreCase = true) }
                                .distinctBy { it.id.lowercase() }
                                .sortedWith(
                                    compareByDescending<YouTubeRoomUser> {
                                        zegoCamRev >= 0 && (it.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(it.id))
                                    }.thenByDescending { it.isSpeaking }
                                )

                            val allCameraEntries = buildList<YouTubeRoomUser> {
                                if (!isStealthMode) {
                                    add(
                                        YouTubeRoomUser(
                                            id = currentUserId,
                                            name = "أنت",
                                            role = myRoomRecord?.role ?: if (isHost) "مضيف" else "مشاهد",
                                            isHost = isHost,
                                            isOnline = true,
                                            isSpeaking = isIntercomTalking && !isMyVoiceModMuted,
                                            hasCameraActive = isCameraActive,
                                            isFrontCamera = isFrontCamera,
                                            avatarBg = Color(0xFF2563EB),
                                            canChangeVideo = hasPlaybackPermission,
                                            isMutedVoice = isMyVoiceModMuted,
                                            voiceLevel = myLiveVoiceLevel,
                                            avatarUrl = currentUserAvatar
                                        )
                                    )
                                }
                                addAll(remoteParticipants)
                            }

                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Top bar: 3 small icon-only buttons with NO text
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp),
                                    horizontalArrangement = Arrangement.Start,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // 1. Camera Settings icon button (no text)
                                    Surface(
                                        onClick = {
                                            isCameraSettingsDialogOpen = !isCameraSettingsDialogOpen
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        shape = CircleShape,
                                        color = if (isCameraSettingsDialogOpen) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isCameraSettingsDialogOpen) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))
                                        ),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Settings,
                                                contentDescription = "إعدادات الكاميرا",
                                                tint = if (isCameraSettingsDialogOpen) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF1E3A8A)),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(6.dp))

                                    // 2. Camera On/Off icon button (no text)
                                    Surface(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            toggleCameraWithPermission()
                                        },
                                        shape = CircleShape,
                                        color = if (isCameraActive) Color(0xFFDC2626) else Color(0xFF10B981),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (isCameraActive) Icons.Default.VideocamOff else Icons.Default.Videocam,
                                                contentDescription = "تشغيل وإطفاء الكاميرا",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(6.dp))

                                    // 3. Switch Front/Back Camera icon button (no text)
                                    Surface(
                                        onClick = {
                                            if (isStealthMode) {
                                                Toast.makeText(context, "وضع التخفي مفعّل: الكاميرا معطلة 👻", Toast.LENGTH_SHORT).show()
                                            } else {
                                                isFrontCamera = !isFrontCamera
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                if (isCameraActive) {
                                                    syncSocket.broadcastCameraState(true, isFrontCamera)
                                                }
                                                Toast.makeText(
                                                    context,
                                                    if (isFrontCamera) "كاميرا أمامية 🤳" else "كاميرا خلفية 📸",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        },
                                        shape = CircleShape,
                                        color = if (isDark) DarkSurface else Color.White,
                                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.FlipCameraAndroid,
                                                contentDescription = "تحويل الكاميرا",
                                                tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                // Collapsible Camera Settings Panel (Layout Modes & Shape - Host Only Arrangement)
                                AnimatedVisibility(visible = isCameraSettingsDialogOpen) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isDark) DarkSurface else Color.White,
                                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "تخطيط وحجم الكاميرات",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                                if (!isHost) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Lock,
                                                            contentDescription = null,
                                                            tint = Color(0xFFD97706),
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                        Text(
                                                            text = "لصاحب الغرفة فقط",
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = Color(0xFFD97706)
                                                        )
                                                    }
                                                }
                                            }

                                            if (!isHost) {
                                                Text(
                                                    text = "ترتيب مربعات الكاميرات من صلاحية صاحب الغرفة فقط. يمكنك تكبير أي كاميرا بشكل فردي بالضغط على زر التكبير داخل المربع.",
                                                    fontSize = 9.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                                )
                                            }

                                            val layoutOptions = YouTubeCameraLayoutMode.values().toList()
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                                modifier = Modifier.alpha(if (isHost) 1f else 0.55f)
                                            ) {
                                                layoutOptions.chunked(2).forEach { pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        pair.forEach { mode ->
                                                            val selected = cameraLayoutMode == mode
                                                            Surface(
                                                                onClick = {
                                                                    if (isHost) {
                                                                        cameraLayoutMode = mode
                                                                        individuallyExpandedUserId = null
                                                                        syncSocket.broadcastCameraLayout(mode.name, cameraBoxSize.name, cameraBoxShape.name)
                                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    } else {
                                                                        Toast.makeText(context, "ترتيب مربعات الكاميرات متاح لصاحب الغرفة فقط 🔒", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                },
                                                                shape = RoundedCornerShape(10.dp),
                                                                color = if (selected) Color(0xFF2563EB) else (if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)),
                                                                border = BorderStroke(
                                                                    1.dp,
                                                                    if (selected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0))
                                                                ),
                                                                modifier = Modifier.weight(1f)
                                                            ) {
                                                                Text(
                                                                    text = mode.label,
                                                                    fontSize = 9.5.sp,
                                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                                    fontFamily = TajawalFontFamily,
                                                                    color = if (selected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                                                    textAlign = TextAlign.Center,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .alpha(if (isHost) 1f else 0.55f),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "شكل الإطار:",
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    CameraBoxShape.values().forEach { shape ->
                                                        val isShapeSelected = cameraBoxShape == shape
                                                        Surface(
                                                            onClick = {
                                                                if (isHost) {
                                                                    cameraBoxShape = shape
                                                                    syncSocket.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, shape.name)
                                                                } else {
                                                                    Toast.makeText(context, "تغيير شكل الإطار متاح لصاحب الغرفة فقط 🔒", Toast.LENGTH_SHORT).show()
                                                                }
                                                            },
                                                            shape = RoundedCornerShape(9.dp),
                                                            color = if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)),
                                                            border = BorderStroke(
                                                                1.dp,
                                                                if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0))
                                                            )
                                                        ) {
                                                            Text(
                                                                text = when (shape) {
                                                                    CameraBoxShape.ROUNDED -> "حواف ناعمة"
                                                                    CameraBoxShape.SQUARE -> "مربع"
                                                                    CameraBoxShape.CIRCLE -> "دائري"
                                                                },
                                                                fontSize = 9.5.sp,
                                                                fontWeight = if (isShapeSelected) FontWeight.Bold else FontWeight.Medium,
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
                                }

                                // Cameras Layout Grid
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val renderCameraSlot: @Composable (YouTubeRoomUser, Modifier, Boolean) -> Unit = { entry, tileModifier, isLarge ->
                                        val isMeEntry = entry.id.equals(currentUserId, ignoreCase = true)
                                        val isRemoteMutedLocally = !isMeEntry && (locallyMutedAudioIds[entry.id.lowercase()] == true)
                                        val isEntryMuted = if (isMeEntry) {
                                            !isIntercomTalking || isMyVoiceModMuted
                                        } else {
                                            entry.isMutedVoice || isRemoteMutedLocally
                                        }
                                        val isIndividuallyExpanded = individuallyExpandedUserId?.equals(entry.id, ignoreCase = true) == true
                                        YouTubeCameraTileWithVoiceBar(
                                            entry = entry,
                                            isMe = isMeEntry,
                                            isLarge = isLarge,
                                            boxShape = activeBoxShape,
                                            isLocalCameraOn = isCameraActive,
                                            isLocalFrontCamera = isFrontCamera,
                                            isMuted = isEntryMuted,
                                            isDark = isDark,
                                            isIndividuallyExpanded = isIndividuallyExpanded,
                                            onToggleIndividualExpand = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                individuallyExpandedUserId = if (isIndividuallyExpanded) null else entry.id
                                            },
                                            onToggleLocalCamera = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                toggleCameraWithPermission()
                                            },
                                            onFlipLocalCamera = {
                                                isFrontCamera = !isFrontCamera
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                                if (isCameraActive) {
                                                    syncSocket.broadcastCameraState(true, isFrontCamera)
                                                }
                                            },
                                            onToggleMute = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (isMeEntry) {
                                                    toggleIntercomWithPermission()
                                                } else {
                                                    val key = entry.id.lowercase()
                                                    val nextMuted = !(locallyMutedAudioIds[key] == true)
                                                    locallyMutedAudioIds[key] = nextMuted
                                                    ZegoCallManager.setRemoteUserAudioMuted(entry.id, nextMuted)
                                                    Toast.makeText(
                                                        context,
                                                        if (nextMuted) "تم كتم صوت ${entry.name} 🔇" else "تم تفعيل صوت ${entry.name} 🔊",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                            modifier = tileModifier
                                        )
                                    }

                                    val locallyFocusedEntry = individuallyExpandedUserId?.let { targetId ->
                                        allCameraEntries.find { it.id.equals(targetId, ignoreCase = true) }
                                    }

                                    if (locallyFocusedEntry != null) {
                                        renderCameraSlot(
                                            locallyFocusedEntry,
                                            Modifier
                                                .fillMaxWidth()
                                                .height(228.dp),
                                            true
                                        )
                                        val restLocalEntries = allCameraEntries.filterNot {
                                            it.id.equals(locallyFocusedEntry.id, ignoreCase = true)
                                        }
                                        if (restLocalEntries.isNotEmpty()) {
                                            LazyRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                items(restLocalEntries, key = { it.id.lowercase() }) { subEntry ->
                                                    renderCameraSlot(
                                                        subEntry,
                                                        Modifier.size(width = 104.dp, height = 114.dp),
                                                        false
                                                    )
                                                }
                                            }
                                        }
                                    } else when (cameraLayoutMode) {
                                        YouTubeCameraLayoutMode.ONE_LARGE_REST_SMALL -> {
                                            if (allCameraEntries.isNotEmpty()) {
                                                renderCameraSlot(
                                                    allCameraEntries[0],
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .height(216.dp),
                                                    true
                                                )
                                            }
                                            if (allCameraEntries.size > 1) {
                                                LazyRow(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    items(allCameraEntries.drop(1), key = { it.id.lowercase() }) { subEntry ->
                                                        renderCameraSlot(
                                                            subEntry,
                                                            Modifier.size(width = 104.dp, height = 114.dp),
                                                            false
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        YouTubeCameraLayoutMode.TWO_LARGE_REST_SMALL -> {
                                            val topPair = allCameraEntries.take(2)
                                            val restEntries = allCameraEntries.drop(2)
                                            if (topPair.isNotEmpty()) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    topPair.forEach { topEntry ->
                                                        renderCameraSlot(
                                                            topEntry,
                                                            Modifier
                                                                .weight(1f)
                                                                .height(186.dp),
                                                            true
                                                        )
                                                    }
                                                    if (topPair.size == 1) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                            if (restEntries.isNotEmpty()) {
                                                LazyRow(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    items(restEntries, key = { it.id.lowercase() }) { subEntry ->
                                                        renderCameraSlot(
                                                            subEntry,
                                                            Modifier.size(width = 104.dp, height = 114.dp),
                                                            false
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        YouTubeCameraLayoutMode.ALL_LARGE -> {
                                            allCameraEntries.forEach { entry ->
                                                renderCameraSlot(
                                                    entry,
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .height(216.dp),
                                                    true
                                                )
                                            }
                                        }
                                        YouTubeCameraLayoutMode.ALL_SMALL -> {
                                            allCameraEntries.chunked(3).forEach { rowChunk ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    rowChunk.forEach { smallEntry ->
                                                        renderCameraSlot(
                                                            smallEntry,
                                                            Modifier
                                                                .weight(1f)
                                                                .height(128.dp),
                                                            false
                                                        )
                                                    }
                                                    repeat(3 - rowChunk.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 4D. INTERCOM / WALKIE-TALKIE SUB-VIEW (تفعيل حقيقي بالصوت عبر Zego + مكبر صوت خارجي + وضع الضغط للتحدث)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.INTERCOM -> {
                            val myUser = roomUsers.find { it.id == currentUserId }
                            val isMutedByMod = myUser?.isMutedVoice == true
                            val activeSpeakers = roomUsers.filter { it.isSpeaking || (it.id == currentUserId && isIntercomTalking) }
                            val pulseTransition = rememberInfiniteTransition(label = "mic_pulse")
                            val pulseScale by pulseTransition.animateFloat(
                                initialValue = 1.0f,
                                targetValue = 1.24f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(850, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "mic_scale"
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Stylish Mode & Speakerphone Toggle Cards
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        onClick = {
                                            isPushToTalkMode = !isPushToTalkMode
                                            if (isPushToTalkMode && isIntercomTalking) {
                                                setIntercomTalkingState(false)
                                            }
                                            try {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            } catch (_: Throwable) {}
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isPushToTalkMode) {
                                            if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)
                                        } else {
                                            if (isDark) DarkSurface else Color.White
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (isPushToTalkMode) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                        ),
                                        shadowElevation = 1.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .background(Color(0xFF2563EB).copy(alpha = 0.14f), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (isPushToTalkMode) Icons.Default.TouchApp else Icons.Default.Mic,
                                                    contentDescription = null,
                                                    tint = Color(0xFF2563EB),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(7.dp))
                                            Text(
                                                text = if (isPushToTalkMode) "اضغط باستمرار" else "مايك مفتوح",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }
                                    }

                                    Surface(
                                        onClick = {
                                            isIntercomLoudspeaker = !isIntercomLoudspeaker
                                            try {
                                                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                                            } catch (_: Throwable) {}
                                            try {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            } catch (_: Throwable) {}
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isIntercomLoudspeaker) {
                                            if (isDark) Color(0xFF064E3B).copy(alpha = 0.5f) else Color(0xFFECFDF5)
                                        } else {
                                            if (isDark) DarkSurface else Color.White
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (isIntercomLoudspeaker) Color(0xFF10B981) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                        ),
                                        shadowElevation = 1.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .background(
                                                        (if (isIntercomLoudspeaker) Color(0xFF10B981) else Color(0xFF64748B)).copy(alpha = 0.14f),
                                                        CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (isIntercomLoudspeaker) Icons.Default.VolumeUp else Icons.Default.Hearing,
                                                    contentDescription = null,
                                                    tint = if (isIntercomLoudspeaker) Color(0xFF10B981) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(7.dp))
                                            Text(
                                                text = if (isIntercomLoudspeaker) "مكبر الصوت" else "سماعة الأذن",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isIntercomLoudspeaker) (if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                            )
                                        }
                                    }
                                }

                                // Animated Radar Rings + Centerpiece Walkie-Talkie Button
                                Box(
                                    modifier = Modifier.size(164.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isIntercomTalking && !isMutedByMod) {
                                        Box(
                                            modifier = Modifier
                                                .size(134.dp)
                                                .scale(pulseScale)
                                                .background(Color(0xFF10B981).copy(alpha = 0.18f), CircleShape)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(150.dp)
                                                .scale(pulseScale * 0.96f)
                                                .border(2.dp, Color(0xFF10B981).copy(alpha = 0.35f), CircleShape)
                                        )
                                    } else if (!isMutedByMod) {
                                        Box(
                                            modifier = Modifier
                                                .size(136.dp)
                                                .border(1.5.dp, Color(0xFF2563EB).copy(alpha = 0.18f), CircleShape)
                                        )
                                    }

                                    val micModifier = if (isPushToTalkMode) {
                                        Modifier.pointerInput(isPushToTalkMode, isMutedByMod) {
                                            detectTapGestures(
                                                onPress = {
                                                    if (isMutedByMod) {
                                                        Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
                                                        return@detectTapGestures
                                                    }
                                                    setIntercomTalkingState(true)
                                                    try {
                                                        tryAwaitRelease()
                                                    } finally {
                                                        setIntercomTalkingState(false)
                                                    }
                                                }
                                            )
                                        }
                                    } else {
                                        Modifier.clickable {
                                            toggleIntercomWithPermission()
                                        }
                                    }

                                    val micGradient = when {
                                        isMutedByMod -> listOf(Color(0xFF64748B), Color(0xFF475569))
                                        isIntercomTalking -> listOf(Color(0xFF10B981), Color(0xFF059669))
                                        else -> listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(120.dp)
                                            .shadow(12.dp, CircleShape)
                                            .clip(CircleShape)
                                            .background(Brush.linearGradient(micGradient), CircleShape)
                                            .border(4.dp, if (isDark) DarkSurface else Color.White, CircleShape)
                                            .then(micModifier),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isMutedByMod) Icons.Default.MicOff else if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone,
                                                contentDescription = "تحدث",
                                                tint = Color.White,
                                                modifier = Modifier.size(44.dp)
                                            )
                                            Text(
                                                text = when {
                                                    isMutedByMod -> "مكتوم"
                                                    isIntercomTalking -> "يبث الآن"
                                                    isPushToTalkMode -> "اضغط"
                                                    else -> "تحدث"
                                                },
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color.White.copy(alpha = 0.92f)
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = when {
                                        isMutedByMod -> if (isDark) Color(0xFF450A0A) else Color(0xFFFEF2F2)
                                        isIntercomTalking -> if (isDark) Color(0xFF064E3B).copy(alpha = 0.6f) else Color(0xFFECFDF5)
                                        else -> if (isDark) DarkSurface else Color.White
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            isMutedByMod -> Color(0xFFEF4444).copy(alpha = 0.4f)
                                            isIntercomTalking -> Color(0xFF10B981).copy(alpha = 0.5f)
                                            else -> if (isDark) DarkBorder else Color(0xFFE2EAFD)
                                        }
                                    )
                                ) {
                                    Text(
                                        text = when {
                                            isMutedByMod -> "المايك مكتوم من قبل المشرف 🔇"
                                            isIntercomTalking -> "البث الصوتي المباشر نشط الآن 🎙️"
                                            isPushToTalkMode -> "اضغط مطولاً على الميكروفون للتحدث"
                                            else -> "اضغط لفتح الميكروفون والتحدث مع الجميع"
                                        },
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = when {
                                            isMutedByMod -> Color(0xFFEF4444)
                                            isIntercomTalking -> if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                                            else -> if (isDark) DarkTextPrimary else Color(0xFF1E3A8A)
                                        },
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                }

                                // Active Speakers Live Chips
                                if (activeSpeakers.isNotEmpty()) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        items(activeSpeakers.distinctBy { it.id.lowercase() }, key = { it.id.lowercase() }) { speaker ->
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = if (isDark) Color(0xFF052E16) else Color(0xFFECFDF5),
                                                border = BorderStroke(1.dp, Color(0xFF10B981))
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.GraphicEq,
                                                        contentDescription = null,
                                                        tint = Color(0xFF10B981),
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = if (speaker.id == currentUserId) "أنت تتحدث" else speaker.name,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "الصوت مباشر بجودة عالية لجميع المتواجدين داخل الغرفة",
                                        fontSize = 10.5.sp,
                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                        fontFamily = TajawalFontFamily
                                    )
                                }

                                // Shared Mic Volume / Sensitivity Bar in Voice Tab
                                MicrophoneSensitivitySliderCard(
                                    micSensitivity = micSensitivity,
                                    onSensitivityChange = { newVal ->
                                        micSensitivity = newVal
                                        if (isIntercomTalking) {
                                            val level = ((newVal - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f)
                                            syncSocket.broadcastVoiceState(true, level)
                                        }
                                    },
                                    isDark = isDark
                                )

                                // Live Zego Audio/Room Diagnostic Card directly below Mic Sensitivity bar
                                ZegoLiveDiagnosticsCard(
                                    context = context,
                                    roomId = zegoAudioRoomId,
                                    roomType = "youtube",
                                    isDark = isDark
                                )

                                // Moved Audio Settings Card into Voice Tab
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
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
                                                text = "إعدادات الصوت الاحترافية 🎙️",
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
                                            subtitle = "منع ارتداد صوت الفيديو داخل الميكروفون",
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
                                                if (isPushToTalkMode && isIntercomTalking) {
                                                    setIntercomTalkingState(false)
                                                }
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        )

                                        SettingsSwitchRow(
                                            title = "بث صوت فيديو الغرفة للأعضاء 🔊",
                                            subtitle = when {
                                                !isHost && !isAppOwner -> "متاح لمضيف الغرفة فقط لتجنب تداخل الأصوات"
                                                useWebViewFallback || resolvedDirectStream == null -> "غير متاح أثناء مشغل الويب IFrame (قيد أمان Chromium يمنع سحب صوت الويب؛ يتفعل مع البث المباشر)"
                                                else -> "بث صوت الفيديو من ExoPlayer عبر غرفة الصوت مع كتم الصوت المحلي لدى المستمعين لمنع التكرار"
                                            },
                                            checked = shareVideoAudioEnabled,
                                            isDark = isDark,
                                            onCheckedChange = { wantShare ->
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (!isHost && !isAppOwner) {
                                                    Toast.makeText(context, "بث صوت الفيديو متاح لمضيف الغرفة فقط", Toast.LENGTH_SHORT).show()
                                                } else if (wantShare) {
                                                    if (!hasJoinedZegoAudio && roomPermissionsReady && !isRoomDisposed) {
                                                        hasJoinedZegoAudio = true
                                                        try {
                                                            ZegoCallManager.joinWatchParty(
                                                                context = context.applicationContext,
                                                                roomId = zegoAudioRoomId,
                                                                userId = currentUserId,
                                                                userName = currentUserName,
                                                                isStealthMode = isStealthMode,
                                                                roomType = "youtube"
                                                            )
                                                        } catch (_: Throwable) {}
                                                    }
                                                    val ok = YouTubeRoomPlaybackHolder.setShareVideoAudio(true)
                                                    if (ok) {
                                                        syncSocket.broadcastVideoAudioShareState(true)
                                                        Toast.makeText(context, "تم تفعيل بث صوت الفيديو لأعضاء الغرفة 🔊", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        syncSocket.broadcastVideoAudioShareState(false)
                                                        Toast.makeText(context, "مشغل IFrame الاحتياطي لا يدعم التقاط الصوت في أندرويد؛ يتفعل عند تشغيل بث مباشر", Toast.LENGTH_LONG).show()
                                                    }
                                                } else {
                                                    YouTubeRoomPlaybackHolder.setShareVideoAudio(false)
                                                    syncSocket.broadcastVideoAudioShareState(false)
                                                    Toast.makeText(context, "تم إيقاف بث صوت الفيديو", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // ----------------------------------------------------
                        // 4E. USERS SUB-VIEW (عرض الأعضاء بشكل حر وأنيق بدون مربعات متداخلة)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.USERS -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                item(key = "invite_friends_header_card") {
                                    Surface(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            inviteSearchQuery = ""
                                            isLoadingInviteFriends = true
                                            isInviteFriendsDialogOpen = true
                                            CloudflareClient.getFriendsList(context) { loaded ->
                                                friendsForInvite = loaded.filter { !it.isBlocked }
                                                isLoadingInviteFriends = false
                                            }
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.28f) else Color(0xFFEFF6FF),
                                        border = BorderStroke(1.dp, if (isDark) Color(0xFF2563EB).copy(alpha = 0.45f) else Color(0xFFBFDBFE)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        Brush.horizontalGradient(
                                                            listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                                        )
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PersonAdd,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "دعوة الأصدقاء",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                                Text(
                                                    text = "أضف أصدقاءك للانضمام فوراً والمشاهدة معك",
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextSecondary else Color(0xFF475569),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = Color.Transparent,
                                                shadowElevation = 2.dp
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .background(
                                                            Brush.horizontalGradient(
                                                                listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                                            ),
                                                            RoundedCornerShape(50)
                                                        )
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.GroupAdd,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Text(
                                                            text = "دعوة",
                                                            fontSize = 11.sp,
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

                                items(roomUsers.distinctBy { it.id.lowercase() }, key = { it.id.lowercase() }) { user ->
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
                                        // Free, unboxed user row: avatar + name + status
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

                                        // Smooth direct permission chips if expanded (no nested border boxes)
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
                                                                val isNowMod = newRole.contains("مشرف")
                                                                val updated = user.copy(role = newRole, canChangeVideo = isNowMod)
                                                                val idx = roomUsers.indexOfFirst { it.id == user.id }
                                                                if (idx >= 0) roomUsers[idx] = updated
                                                                syncSocket.broadcastMemberAction(user.id, if (isNowMod) "SET_MODERATOR" else "DEMOTE")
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
                                                                chatMessages.add(YouTubeChatMessage("ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}", currentUserName, text, "الآن", true))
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
                        // 4F. SETTINGS SUB-VIEW (معلومات الغرفة، تقديم وتأخير، هوكي توكي، كاميرات، وزر الخروج)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.SETTINGS -> {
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
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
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

                                // 2. Video Playback & Seek Controls (تقديم وتأخير وايقاف متزامن)
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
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
                                                    text = "التحكم في تشغيل وتقديم وتأخير الفيديو",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                            }
                                            Text(
                                                text = "${formatTime(displayPositionSec)} / ${formatTime(totalDurationSec)}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDC2626)
                                            )
                                        }

                                         if (hasPlaybackPermission) {
                                             // Seek Slider
                                             Slider(
                                                 value = displayPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)),
                                                 onValueChange = {
                                                     isScrubbingVideoSlider = true
                                                     sliderScrubSec = it
                                                 },
                                                 onValueChangeFinished = {
                                                     val target = sliderScrubSec
                                                     isScrubbingVideoSlider = false
                                                     performSeek(target)
                                                 },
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
                                                     onClick = { performSeek(displayPositionSec - 10f) }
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
                                                     onClick = { performSeek(displayPositionSec + 10f) }
                                                 )

                                                 // Restart from beginning
                                                 PlaybackControlButton(
                                                     icon = Icons.Default.Replay,
                                                     label = "من البداية",
                                                     color = Color(0xFF2563EB),
                                                     onClick = { performSeek(0f) }
                                                 )
                                             }
                                         } else {
                                             Surface(
                                                 shape = RoundedCornerShape(12.dp),
                                                 color = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                                                 border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                                 modifier = Modifier.fillMaxWidth()
                                             ) {
                                                 Row(
                                                     modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                     verticalAlignment = Alignment.CenterVertically,
                                                     horizontalArrangement = Arrangement.SpaceBetween
                                                 ) {
                                                     Row(
                                                         verticalAlignment = Alignment.CenterVertically,
                                                         horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                         modifier = Modifier.weight(1f)
                                                     ) {
                                                         Icon(
                                                             imageVector = Icons.Default.Lock,
                                                             contentDescription = null,
                                                             tint = Color(0xFF64748B),
                                                             modifier = Modifier.size(16.dp)
                                                         )
                                                         Text(
                                                             text = "شريط التقديم والإيقاف متاح لصاحب الغرفة أو من يمنحه الإذن فقط",
                                                             fontSize = 11.sp,
                                                             fontFamily = TajawalFontFamily,
                                                             color = if (isDark) DarkTextSecondary else Color(0xFF475569)
                                                         )
                                                     }
                                                     Surface(
                                                         onClick = { resyncRoomNow() },
                                                         shape = RoundedCornerShape(8.dp),
                                                         color = Color(0xFF2563EB)
                                                     ) {
                                                         Text(
                                                             text = "مزامنة ⚡",
                                                             fontSize = 11.sp,
                                                             fontWeight = FontWeight.Bold,
                                                             fontFamily = TajawalFontFamily,
                                                             color = Color.White,
                                                             modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                         )
                                                     }
                                                 }
                                             }
                                         }

                                         Row(
                                             modifier = Modifier.fillMaxWidth(),
                                             horizontalArrangement = Arrangement.SpaceBetween,
                                             verticalAlignment = Alignment.CenterVertically
                                         ) {
                                             Text(
                                                 text = if (isPlayerExpanded) "تصغير شاشة العرض" else "تكبير شاشة العرض",
                                                 fontSize = 12.sp,
                                                 fontFamily = TajawalFontFamily,
                                                 color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                             )
                                             Switch(
                                                 checked = isPlayerExpanded,
                                                 onCheckedChange = { isPlayerExpanded = it }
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
                                                        text = "مستوى صوت فيديو يوتيوب",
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
                                                    YouTubeRoomPlaybackHolder.applyUserVolume(newVol)
                                                },
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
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

                                // 3. Microphone Sensitivity Bar Only (باقي إعدادات الصوت والكاميرا نُقلت إلى واجهاتهما الخاصة)
                                MicrophoneSensitivitySliderCard(
                                    micSensitivity = micSensitivity,
                                    onSensitivityChange = { newVal ->
                                        micSensitivity = newVal
                                        if (isIntercomTalking) {
                                            val level = ((newVal - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f)
                                            syncSocket.broadcastVoiceState(true, level)
                                        }
                                    },
                                    isDark = isDark
                                )

                                // 4. Exit Room Action Card (زر مغادرة / إنهاء الغرفة في حاوية الضبط)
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
                                            shape = RoundedCornerShape(13.dp),
                                            color = Color.Transparent,
                                            shadowElevation = 2.dp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.horizontalGradient(listOf(Color(0xFFEF4444), Color(0xFFB91C1C))),
                                                        RoundedCornerShape(13.dp)
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.ExitToApp,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(17.dp)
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
                                        }

                                        if (isAppOwner && !(isHost && !isStealthMode)) {
                                            Surface(
                                                onClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    YouTubeRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, msg ->
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                        exitRoomCleanly()
                                                    }
                                                },
                                                shape = RoundedCornerShape(13.dp),
                                                color = Color(0xFF991B1B),
                                                shadowElevation = 2.dp,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(42.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxSize(),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DeleteForever,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(17.dp)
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

            // Real YouTube Search Results Modal (strictly for Host, App Owner, or Room Moderator)
            if (isSearchModalOpen && canUseRoomSearch) {
                val isModalDark = isAppInDarkTheme()
                Dialog(
                    onDismissRequest = { isSearchModalOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeRoomSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureRoomDialogWindow()
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (isModalDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isModalDark) DarkBorder else Color(0xFFE2EAFD)),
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
                                    Icon(Icons.Default.SmartDisplay, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(22.dp))
                                    Text(
                                        text = "نتائج بحث يوتيوب المباشرة 🎬",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isModalDark) DarkTextPrimary else Color(0xFF0F172A)
                                    )
                                }
                                IconButton(onClick = { isSearchModalOpen = false }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = if (isModalDark) DarkTextSecondary else Color(0xFF94A3B8))
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            val modalSearchTok = appTokens()
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        "ابحث في يوتيوب...",
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = modalSearchTok.textSecondary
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
                                    color = modalSearchTok.textPrimary,
                                    fontWeight = FontWeight.Medium
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = modalSearchTok.textPrimary,
                                    unfocusedTextColor = modalSearchTok.textPrimary,
                                    focusedContainerColor = modalSearchTok.pillBg,
                                    unfocusedContainerColor = modalSearchTok.pillBg,
                                    focusedBorderColor = modalSearchTok.primary,
                                    unfocusedBorderColor = modalSearchTok.border,
                                    cursorColor = modalSearchTok.primary
                                ),
                                trailingIcon = {
                                    IconButton(onClick = { executeSearch(searchQuery) }) {
                                        Icon(Icons.Default.Search, contentDescription = "بحث", tint = modalSearchTok.primary, modifier = Modifier.size(18.dp))
                                    }
                                },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { executeSearch(searchQuery) })
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            if (isSearchingRealYouTube) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = Color(0xFF2563EB))
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(realSearchResults, key = { it.id }) { item ->
                                        Surface(
                                            onClick = { playSelectedVideo(item) },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (isModalDark) DarkSurfaceVariant else Color.White,
                                            border = BorderStroke(1.dp, if (isModalDark) DarkBorder else Color(0xFFE2EAFD)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 90.dp, height = 60.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color.Black)
                                                ) {
                                                    AsyncImage(
                                                        model = item.thumbnailUrl,
                                                        contentDescription = item.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = item.title,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isModalDark) DarkTextPrimary else Color(0xFF0F172A),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = item.channelTitle,
                                                        fontSize = 10.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isModalDark) DarkTextSecondary else Color(0xFF475569)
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
            // EXIT ROOM CONFIRMATION DIALOG (Modern, Theme-Matching)
            // ====================================================
            if (isExitConfirmDialogOpen) {
                val isDialogDark = isAppInDarkTheme()
                Dialog(
                    onDismissRequest = { isExitConfirmDialogOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeRoomSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureRoomDialogWindow()
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .clip(RoundedCornerShape(22.dp)),
                        shape = RoundedCornerShape(22.dp),
                        color = if (isDialogDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isDialogDark) DarkBorder else Color(0xFFE2E8F0)),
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
                                    .background(if (isDialogDark) Color(0xFF450A0A) else Color(0xFFFEF2F2), CircleShape)
                                    .border(1.dp, Color(0xFFFECACA).copy(alpha = if (isDialogDark) 0.35f else 1f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Logout,
                                    contentDescription = null,
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Text(
                                text = if (isHost) "هل تريد الخروج وإنهاء الغرفة؟" else "هل تود الخروج من الغرفة؟",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDialogDark) DarkTextPrimary else Color(0xFF0F172A),
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = if (isHost)
                                    "سيتم إغلاق الغرفة للجميع وإنهاء المشاهدة المتزامنة."
                                else
                                    "يمكنك العودة للانضمام إلى الغرفة لاحقاً.",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (isDialogDark) DarkTextSecondary else Color(0xFF64748B),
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
                                        containerColor = if (isDialogDark) DarkSurfaceVariant else Color(0xFFF1F5F9),
                                        contentColor = if (isDialogDark) DarkTextPrimary else Color(0xFF334155)
                                    ),
                                    border = BorderStroke(1.dp, if (isDialogDark) DarkBorder else Color(0xFFCBD5E1))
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
                                            YouTubeRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, _ -> }
                                        }
                                        exitRoomCleanly()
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
                                        YouTubeRoomManager.deleteRoomAsHostOrOwner(context, roomId) { _, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            exitRoomCleanly()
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

            // ====================================================
            // INVITE FRIENDS DIALOG (إضافة صديق للغرفة مع بحث)
            // ====================================================
            if (isInviteFriendsDialogOpen) {
                val isDialogDark = isAppInDarkTheme()
                val modalBg = if (isDialogDark) DarkSurface else Color.White
                val modalBorder = if (isDialogDark) DarkBorder else Color(0xFFE2E8F0)
                val modalTextPrimary = if (isDialogDark) DarkTextPrimary else Color(0xFF0F172A)
                val modalTextSecondary = if (isDialogDark) DarkTextSecondary else Color(0xFF64748B)
                val searchContainerBg = if (isDialogDark) DarkBg else Color(0xFFF1F5F9)

                val filteredFriends = remember(inviteSearchQuery, friendsForInvite, currentUserId) {
                    val q = inviteSearchQuery.trim()
                    friendsForInvite.filter { friend ->
                        !friend.id.equals(currentUserId, ignoreCase = true) &&
                            (q.isEmpty() ||
                                friend.name.contains(q, ignoreCase = true) ||
                                friend.username.contains(q, ignoreCase = true))
                    }
                }

                Dialog(
                    onDismissRequest = { isInviteFriendsDialogOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeRoomSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureRoomDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = modalBg,
                            border = BorderStroke(1.dp, modalBorder),
                            shadowElevation = 12.dp,
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .fillMaxHeight(0.76f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Header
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
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isDialogDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PersonAdd,
                                                contentDescription = null,
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = "إضافة صديق إلى الغرفة",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = modalTextPrimary
                                            )
                                            Text(
                                                text = roomTitle,
                                                fontSize = 10.5.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = modalTextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = { isInviteFriendsDialogOpen = false },
                                        modifier = Modifier
                                            .size(32.dp)
                                            .background(searchContainerBg, CircleShape)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "إغلاق",
                                            tint = modalTextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                // Top Search Bar
                                val inviteSearchTok = appTokens()
                                OutlinedTextField(
                                    value = inviteSearchQuery,
                                    onValueChange = { inviteSearchQuery = it },
                                    placeholder = {
                                        Text(
                                            text = "ابحث عن صديق بالاسم أو المعرّف...",
                                            fontSize = 12.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = inviteSearchTok.textSecondary
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = "بحث",
                                            tint = inviteSearchTok.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    trailingIcon = {
                                        if (inviteSearchQuery.isNotEmpty()) {
                                            IconButton(onClick = { inviteSearchQuery = "" }) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "مسح",
                                                    tint = inviteSearchTok.textSecondary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = inviteSearchTok.textPrimary,
                                        unfocusedTextColor = inviteSearchTok.textPrimary,
                                        focusedBorderColor = inviteSearchTok.primary,
                                        unfocusedBorderColor = inviteSearchTok.border,
                                        focusedContainerColor = inviteSearchTok.pillBg,
                                        unfocusedContainerColor = inviteSearchTok.pillBg,
                                        cursorColor = inviteSearchTok.primary
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // Friends List
                                if (isLoadingInviteFriends && friendsForInvite.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = Color(0xFF2563EB), modifier = Modifier.size(30.dp))
                                    }
                                } else if (filteredFriends.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Group,
                                                contentDescription = null,
                                                tint = modalTextSecondary,
                                                modifier = Modifier.size(38.dp)
                                            )
                                            Text(
                                                text = if (inviteSearchQuery.isBlank()) "لا يوجد أصدقاء في قائمتك حالياً" else "لا توجد نتائج مطابقة للبحث",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFamily = TajawalFontFamily,
                                                color = modalTextSecondary
                                            )
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(filteredFriends, key = { it.id }) { friend ->
                                            val isAlreadyInvited = invitedFriendIds.contains(friend.id)
                                            val isSendingThis = sendingInviteFriendId == friend.id
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (isDialogDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                                border = BorderStroke(1.dp, modalBorder),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    // Friend Avatar
                                                    Box(modifier = Modifier.size(42.dp)) {
                                                        val avatarModel = CloudflareClient.resolveAvatarModel(
                                                            context,
                                                            friend.avatarUrl,
                                                            friend.id,
                                                            friend.name
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .clip(CircleShape)
                                                                .background(Color(0xFFDBEAFE)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            if (avatarModel.toString().isNotBlank()) {
                                                                AsyncImage(
                                                                    model = avatarModel,
                                                                    contentDescription = friend.name,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier.fillMaxSize()
                                                                )
                                                            } else {
                                                                Text(
                                                                    text = friend.name.take(1).uppercase().ifBlank { "ص" },
                                                                    fontSize = 15.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = Color(0xFF2563EB)
                                                                )
                                                            }
                                                        }
                                                        Box(
                                                            modifier = Modifier
                                                                .size(11.dp)
                                                                .align(Alignment.BottomEnd)
                                                                .background(
                                                                    if (friend.isOnline) Color(0xFF10B981) else Color(0xFF94A3B8),
                                                                    CircleShape
                                                                )
                                                                .border(1.5.dp, modalBg, CircleShape)
                                                        )
                                                    }

                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = friend.name,
                                                            fontSize = 13.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = modalTextPrimary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (friend.username.isNotBlank()) {
                                                            Text(
                                                                text = "@${friend.username}",
                                                                fontSize = 11.sp,
                                                                fontFamily = TajawalFontFamily,
                                                                color = modalTextSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }

                                                    Button(
                                                        onClick = {
                                                            if (isSendingThis || isAlreadyInvited) return@Button
                                                            sendingInviteFriendId = friend.id
                                                            YouTubeRoomManager.inviteFriendToRoom(
                                                                context = context,
                                                                roomId = roomId,
                                                                roomTitle = roomTitle,
                                                                roomCode = roomCode,
                                                                privacyMode = serverRoomPrivacyMode,
                                                                friendId = friend.id
                                                            ) { ok, msg ->
                                                                sendingInviteFriendId = null
                                                                if (ok) {
                                                                    if (!invitedFriendIds.contains(friend.id)) {
                                                                        invitedFriendIds.add(friend.id)
                                                                    }
                                                                    Toast.makeText(
                                                                        context,
                                                                        "تم إرسال دعوة الغرفة إلى ${friend.name}",
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                } else {
                                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        },
                                                        enabled = !isSendingThis,
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = if (isAlreadyInvited) Color(0xFF10B981) else Color(0xFF2563EB)
                                                        ),
                                                        modifier = Modifier.height(34.dp)
                                                    ) {
                                                        if (isSendingThis) {
                                                            CircularProgressIndicator(
                                                                color = Color.White,
                                                                strokeWidth = 2.dp,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                        } else {
                                                            Text(
                                                                text = if (isAlreadyInvited) "تمت الإضافة ✓" else "إضافة",
                                                                fontSize = 11.5.sp,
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
                }
            }
        }
    }

    if (isFullscreenPlay) {
        val isLocalVolMuted = videoVolume <= 0.01f
        SharedFullscreenLandscapeShell(
            roomUsers = roomUsers,
            chatMessages = chatMessages,
            currentUserId = currentUserId,
            isLocalTalking = isIntercomTalking,
            isLocalCameraActive = isCameraActive,
            isFillScreen = isFullscreenFillScreen,
            onToggleFillScreen = {
                val next = !isFullscreenFillScreen
                isFullscreenFillScreen = next
                FullscreenHudPrefs.setFillScreen(context, next)
                YouTubeRoomPlaybackHolder.setFullscreenFill(next)
            },
            onExitFullscreen = {
                YouTubeRoomPlaybackHolder.markFullscreenTransition()
                isFullscreenPlay = false
            },
            mediaContent = {
                when {
                    currentVideo.id.isBlank() -> {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.SmartDisplay, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(48.dp))
                        }
                    }
                    !useWebViewFallback && resolvedDirectStream != null -> {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    textureViewRefHolder.set(this)
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                            YouTubeRoomPlaybackHolder.onSurfaceTextureAvailable(this@apply, st)
                                        }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                            YouTubeRoomPlaybackHolder.onSurfaceTextureSizeChanged(this@apply)
                                        }
                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                            return YouTubeRoomPlaybackHolder.onSurfaceTextureDestroyed(st)
                                        }
                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                    }
                                    YouTubeRoomPlaybackHolder.attachTextureView(this)
                                }
                            },
                            update = { tv ->
                                textureViewRefHolder.set(tv)
                                YouTubeRoomPlaybackHolder.attachTextureView(tv)
                            },
                            onRelease = { tv ->
                                textureViewRefHolder.compareAndSet(tv, null)
                                YouTubeRoomPlaybackHolder.detachTextureView(tv)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    isWebViewMounted -> {
                        AndroidView(
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    val wv = YouTubeRoomPlaybackHolder.getOrCreateRetainedWebView(ctx) {}
                                    webViewRefHolder.set(wv)
                                    removeAllViews()
                                    addView(wv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                }
                            },
                            update = { container ->
                                val child = container.getChildAt(0) as? WebView
                                if (child != null && child.tag != "wv_destroyed") {
                                    webViewRefHolder.set(child)
                                    try {
                                        child.onResume()
                                        child.resumeTimers()
                                    } catch (_: Throwable) {}
                                }
                            },
                            onRelease = { container ->
                                val wv = container.getChildAt(0) as? WebView
                                if (wv != null) {
                                    webViewRefHolder.compareAndSet(wv, null)
                                    YouTubeRoomPlaybackHolder.detachRetainedWebView(wv, container)
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color(0xFF3B82F6), strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                        }
                    }
                }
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
                        YouTubeRoomPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                    }
                )
            },
            mediaVolume = videoVolume,
            isMediaMuted = isLocalVolMuted,
            onMediaVolumeChange = { vol -> YouTubeRoomPlaybackHolder.applyUserVolume(vol) },
            onToggleMediaMute = {
                YouTubeRoomPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
            },
            onToggleMic = { setIntercomTalkingState(!isIntercomTalking) },
            onToggleCamera = { toggleCameraWithPermission() },
            onSendMessage = { msg -> syncSocket.broadcastChatMessage(msg) },
            canSeek = hasPlaybackPermission && currentVideo.id.isNotBlank() && totalDurationSec > 1.5f,
            isLiveStream = false,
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
            onSearchQueryChange = if (canUseRoomSearch) ({ q -> searchQuery = q }) else null,
            onSearchSubmit = if (canUseRoomSearch) ({ q -> executeSearch(q) }) else null,
            searchPlaceholder = "بحث يوتيوب أو رابط...",
            searchResults = remember(realSearchResults.toList(), videoCatalog.toList(), searchQuery, currentVideo.id) {
                val baseList = if (realSearchResults.isNotEmpty() && searchQuery.isNotBlank()) realSearchResults else videoCatalog
                baseList.distinctBy { it.id }.take(25).map { v ->
                    FullscreenSearchResultItem(
                        id = v.id,
                        title = v.title,
                        subtitle = v.channelTitle,
                        badge = v.duration,
                        thumbnailUrl = v.thumbnailUrl,
                        isCurrent = v.id == currentVideo.id
                    )
                }
            },
            isSearching = isSearchingRealYouTube,
            onSelectSearchResult = { item ->
                val target = realSearchResults.firstOrNull { it.id == item.id }
                    ?: videoCatalog.firstOrNull { it.id == item.id }
                if (target != null) {
                    playSelectedVideo(target)
                }
            }
        )
    }
}

// ----------------------------------------------------
// HELPER COMPOSABLE SUB-COMPONENTS
// ----------------------------------------------------
@Composable
internal fun InlinePermissionChip(
    label: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = color.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
        modifier = modifier.heightIn(min = 36.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun YouTubeDockIconButton(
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
                            fontFamily = FontFamily.SansSerif,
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
internal fun PlaybackControlButton(
    icon: ImageVector,
    label: String,
    color: Color,
    isLarge: Boolean = false,
    onClick: () -> Unit
) {
    val isDark = isAppInDarkTheme()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(if (isLarge) 16.dp else 13.dp),
            color = if (isLarge) color else color.copy(alpha = 0.12f),
            border = if (isLarge) null else BorderStroke(1.dp, color.copy(alpha = 0.28f)),
            shadowElevation = if (isLarge) 3.dp else 0.dp,
            modifier = Modifier.size(if (isLarge) 48.dp else 38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (isLarge) Color.White else color,
                    modifier = Modifier.size(if (isLarge) 26.dp else 20.dp)
                )
            }
        }
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = if (isDark) DarkTextSecondary else Color(0xFF475569)
        )
    }
}

@Composable
internal fun YouTubeCameraTileWithVoiceBar(
    entry: YouTubeRoomUser,
    isMe: Boolean,
    isLarge: Boolean,
    boxShape: Shape,
    isLocalCameraOn: Boolean,
    isLocalFrontCamera: Boolean,
    isMuted: Boolean,
    isDark: Boolean,
    isIndividuallyExpanded: Boolean = false,
    onToggleIndividualExpand: () -> Unit = {},
    onToggleLocalCamera: () -> Unit,
    onFlipLocalCamera: () -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tileContext = LocalContext.current
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision
    val hasZegoCamOpen = if (!isMe) ZegoCallManager.isWatchPartyRemoteCameraOpen(entry.id) else isLocalCameraOn
    val isRemoteVideoReady = if (!isMe) ZegoCallManager.isWatchPartyVideoReady(entry.id) else isLocalCameraOn
    val isCamActive = if (isMe) isLocalCameraOn else (entry.hasCameraActive || hasZegoCamOpen)
    val isActiveSpeaking = entry.isSpeaking && !isMuted
    val borderColor = when {
        isActiveSpeaking -> Color(0xFF10B981)
        isCamActive -> Color(0xFF2563EB)
        else -> if (isDark) DarkBorder else Color(0xFFCBD5E1)
    }
    val resolvedAvatarModel = remember(entry.id, entry.name, entry.avatarUrl) {
        CloudflareClient.resolveAvatarModel(tileContext, entry.avatarUrl, entry.id, entry.name)
    }
    val hasProfilePhoto = resolvedAvatarModel.toString().isNotBlank()

    val cameraAspectRatio = if (boxShape == CircleShape) 1f else 0.75f
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Main Camera Frame — tightly hugs the phone portrait feed with zero gap and a thin border
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxHeight()
                .aspectRatio(cameraAspectRatio, matchHeightConstraintsFirst = true)
                .clip(boxShape)
                .background(
                    if (isCamActive) Color(0xFF090E1A)
                    else if (isDark) DarkSurface else Color(0xFFF1F5F9)
                )
                .border(
                    width = if (isActiveSpeaking) 1.5.dp else if (isCamActive) 1.dp else 0.8.dp,
                    color = borderColor,
                    shape = boxShape
                )
                .clickable(enabled = isMe && isLocalCameraOn) {
                    onFlipLocalCamera()
                },
            contentAlignment = Alignment.Center
        ) {
            if (isMe) {
                if (isLocalCameraOn) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).also { tv ->
                                ZegoCallManager.attachWatchPartyLocalView(tv)
                            }
                        },
                        update = { tv ->
                            if (zegoStreamRev >= 0) {
                                ZegoCallManager.attachWatchPartyLocalView(tv)
                            }
                        },
                        onRelease = {
                            ZegoCallManager.attachWatchPartyLocalView(null)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    // Subtle live indicator dot
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(if (isLarge) 8.dp else 5.dp)
                            .size(if (isLarge) 9.dp else 7.dp)
                            .background(Color(0xFF10B981), CircleShape)
                            .border(1.dp, Color.White, CircleShape)
                    )
                } else {
                    // Camera is OFF: cleanly display user's profile picture or initial without any open-camera prompt box
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(entry.avatarBg.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isLarge) 50.dp else 30.dp)
                                .background(entry.avatarBg.copy(alpha = 0.22f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = entry.name.take(1).ifBlank { "أ" },
                                color = entry.avatarBg,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isLarge) 19.sp else 12.sp
                            )
                        }
                        if (hasProfilePhoto) {
                            AsyncImage(
                                model = resolvedAvatarModel,
                                contentDescription = entry.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            } else {
                if (isCamActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0B1120)),
                        contentAlignment = Alignment.Center
                    ) {
                        key(entry.id) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).also { tv ->
                                        ZegoCallManager.attachWatchPartyRemoteView(entry.id, tv)
                                    }
                                },
                                update = { tv ->
                                    if (zegoStreamRev >= 0) {
                                        ZegoCallManager.attachWatchPartyRemoteView(entry.id, tv)
                                    }
                                },
                                onRelease = {
                                    ZegoCallManager.attachWatchPartyRemoteView(entry.id, null)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (!isRemoteVideoReady) {
                            Box(
                                modifier = Modifier
                                    .size(if (isLarge) 54.dp else 32.dp)
                                    .clip(CircleShape)
                                    .background(entry.avatarBg)
                                    .border(
                                        2.dp,
                                        if (isActiveSpeaking) Color(0xFF10B981) else Color.White.copy(alpha = 0.25f),
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = entry.name.take(1),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isLarge) 20.sp else 12.sp
                                )
                                if (hasProfilePhoto) {
                                    AsyncImage(
                                        model = resolvedAvatarModel,
                                        contentDescription = entry.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(if (isLarge) 8.dp else 5.dp)
                                .size(if (isLarge) 9.dp else 7.dp)
                                .background(Color(0xFF10B981), CircleShape)
                                .border(1.dp, Color.White, CircleShape)
                        )
                    }
                } else {
                    // Friend's camera is OFF: display their profile picture filling the camera tile
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(entry.avatarBg.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isLarge) 50.dp else 30.dp)
                                .background(entry.avatarBg.copy(alpha = 0.22f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = entry.name.take(1).ifBlank { "ص" },
                                color = entry.avatarBg,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isLarge) 19.sp else 12.sp
                            )
                        }
                        if (hasProfilePhoto) {
                            AsyncImage(
                                model = resolvedAvatarModel,
                                contentDescription = entry.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            // Individual Local Enlarge / Shrink Button (does not affect other participants)
            Surface(
                onClick = onToggleIndividualExpand,
                shape = CircleShape,
                color = Color(0x90000000),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (isLarge) 7.dp else 4.dp)
                    .size(if (isLarge) 26.dp else 20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isIndividuallyExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        contentDescription = if (isIndividuallyExpanded) "تصغير الكاميرا" else "تكبير الكاميرا",
                        tint = Color.White,
                        modifier = Modifier.size(if (isLarge) 16.dp else 13.dp)
                    )
                }
            }

            // Sleek Glass Name Badge at Bottom
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xB8000000),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (isLarge) 6.dp else 3.dp)
            ) {
                Text(
                    text = if (isMe) "أنت" else entry.name,
                    fontSize = if (isLarge) 10.sp else 8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = if (isLarge) 8.dp else 4.dp, vertical = 1.dp)
                )
            }
        }

        // Side Vertical Voice Meter + Mute Button directly beneath it
        Column(
            modifier = Modifier
                .width(if (isLarge) 20.dp else 16.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            YouTubeVerticalVoiceMeter(
                isSpeaking = isActiveSpeaking,
                level = entry.voiceLevel,
                isDark = isDark,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            Surface(
                onClick = onToggleMute,
                shape = CircleShape,
                color = if (isMuted) Color(0xFFDC2626) else if (isActiveSpeaking) Color(0xFF10B981) else (if (isDark) DarkSurfaceVariant else Color(0xFFE2E8F0)),
                shadowElevation = 1.dp,
                modifier = Modifier.size(if (isLarge) 24.dp else 20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isMuted) {
                            if (isMe) Icons.Default.MicOff else Icons.Default.VolumeOff
                        } else {
                            if (isMe) Icons.Default.Mic else Icons.Default.VolumeUp
                        },
                        contentDescription = if (isMuted) "مكتوم" else "صوت",
                        tint = if (isMuted || isActiveSpeaking) Color.White else (if (isDark) DarkTextSecondary else Color(0xFF475569)),
                        modifier = Modifier.size(if (isLarge) 13.dp else 11.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun YouTubeVerticalVoiceMeter(
    isSpeaking: Boolean,
    level: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val activeTransition = rememberInfiniteTransition(label = "yt_voice_bars")
    val waveA by activeTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(260, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar_a"
    )
    val waveB by activeTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(210, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar_b"
    )
    val clampedLevel = level.coerceIn(0.3f, 1.0f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isDark) Color(0xFF0F172A) else Color(0xFFE2E8F0).copy(alpha = 0.65f))
            .border(
                0.75.dp,
                if (isSpeaking) Color(0xFF10B981).copy(alpha = 0.5f) else (if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 3.dp, vertical = 4.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Bottom
        ) {
            val fractions = if (isSpeaking) {
                listOf(
                    (waveA * clampedLevel).coerceIn(0.18f, 1f),
                    (waveB * clampedLevel).coerceIn(0.22f, 1f),
                    (((waveA + waveB) * 0.5f) * clampedLevel).coerceIn(0.18f, 1f)
                )
            } else {
                listOf(0.14f, 0.14f, 0.14f)
            }
            fractions.forEach { frac ->
                val barColor = when {
                    !isSpeaking -> Color(0xFF64748B)
                    frac > 0.75f -> Color(0xFFFFD700)
                    else -> Color(0xFF10B981)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(frac)
                        .clip(RoundedCornerShape(50))
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
internal fun MicrophoneSensitivitySliderCard(
    micSensitivity: Float,
    onSensitivityChange: (Float) -> Unit,
    isDark: Boolean
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isDark) DarkSurface else Color.White,
        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = Color(0xFF10B981),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "حساسية وقوة التقاط الميكروفون",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                    )
                }
                Text(
                    text = "${(micSensitivity * 100).toInt()}%",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF10B981)
                )
            }
            Slider(
                value = micSensitivity,
                onValueChange = onSensitivityChange,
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

@Composable
internal fun SettingsSwitchRow(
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
                uncheckedTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
            )
        )
    }
}

@Composable
internal fun YouTubeRoomVoiceBubble(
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
                    val d = (it.duration / 1000).coerceAtLeast(1)
                    totalSec = d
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
            .widthIn(min = 156.dp, max = 215.dp)
            .padding(vertical = 2.dp)
    ) {
        Surface(
            onClick = { togglePlay() },
            shape = CircleShape,
            color = accentBg,
            modifier = Modifier.size(30.dp)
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
                    fontSize = 8.5.sp,
                    color = fgColor,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = timeStr,
                    fontSize = 7.5.sp,
                    color = subColor,
                    fontFamily = TajawalFontFamily,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}


