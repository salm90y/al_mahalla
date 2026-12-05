package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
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
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import com.almahala.netplay.ui.RoomCameraHelper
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
    val imageUrl: String? = null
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
    val isMutedChat: Boolean = false
)

// Initial library
val INITIAL_YOUTUBE_CATALOG = listOf(
    YouTubeVideoItem(
        id = "X2YnP50cwNU",
        title = "تلاوة سورة البقرة كاملة بصوت القارئ مشاري راشد العفاسي",
        channelTitle = "تلاوات القرآن الكريم المباركة",
        duration = "01:49:10",
        viewCount = "14.2M مشاهدة",
        publishedTime = "منذ 3 أشهر",
        thumbnailUrl = "https://img.youtube.com/vi/X2YnP50cwNU/hqdefault.jpg",
        category = "يوتيوب",
        isLive = false
    ),
    YouTubeVideoItem(
        id = "o50N3-OaGdM",
        title = "أفريقيا 4K - رحلة مذهلة في عالم الطبيعة والحياة البرية",
        channelTitle = "BBC Earth Explorations",
        duration = "10:15",
        viewCount = "8.4M مشاهدة",
        publishedTime = "منذ 4 أشهر",
        thumbnailUrl = "https://img.youtube.com/vi/o50N3-OaGdM/hqdefault.jpg",
        category = "يوتيوب",
        isLive = false
    ),
    YouTubeVideoItem(
        id = "wnhvanMdx4s",
        title = "الأرض من الفضاء 4K - مشاهد مذهلة من محطة الفضاء الدولية",
        channelTitle = "NASA Ultra HD",
        duration = "22:30",
        viewCount = "6.1M مشاهدة",
        publishedTime = "منذ شهرين",
        thumbnailUrl = "https://img.youtube.com/vi/wnhvanMdx4s/hqdefault.jpg",
        category = "يوتيوب",
        isLive = false
    ),
    YouTubeVideoItem(
        id = "dQw4w9WgXcQ",
        title = "كلاسيكيات وموسيقى عالمية شهيرة بجودة عالية HD",
        channelTitle = "Global Classics HD",
        duration = "03:33",
        viewCount = "1.5B مشاهدة",
        publishedTime = "كلاسيكي",
        thumbnailUrl = "https://img.youtube.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
        category = "يوتيوب",
        isLive = false
    )
)

private fun formatTime(seconds: Float): String {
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
    initialVideoId: String = "dQw4w9WgXcQ",
    roomTitle: String = "سينما اليوتيوب",
    roomCode: String = "#YT-9024",
    isStealthMode: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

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
    val isAppOwner = remember { YouTubeRoomManager.isAppOwner(context) }
    var serverRoomHostId by remember(roomId) { mutableStateOf("") }
    var serverRoomHostName by remember(roomId) { mutableStateOf("") }
    val isHost = remember(roomId, currentUserId, currentUserName, serverRoomHostId, serverRoomHostName) {
        val inMemoryMatch = YouTubeRoomManager.getActiveRoomsSnapshot().find { it.roomId == roomId }?.let {
            it.hostId == currentUserId || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, ignoreCase = true))
        } == true
        val localMatch = YouTubeRoomManager.loadRoomsLocally(context).find { it.roomId == roomId }?.let {
            it.hostId == currentUserId || (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, ignoreCase = true))
        } == true
        val serverMatch = (serverRoomHostId.isNotBlank() && serverRoomHostId == currentUserId) ||
            (serverRoomHostName.isNotBlank() && serverRoomHostName.equals(currentUserName, ignoreCase = true))
        inMemoryMatch || localMatch || serverMatch
    }

    // Sub-tab selection (PLAYER default)
    var activeSubTab by remember { mutableStateOf<YouTubeRoomSubTab>(YouTubeRoomSubTab.PLAYER) }
    var unreadChatCount by remember { mutableIntStateOf(0) }
    var isSyncConnected by remember { mutableStateOf(false) }
    var isPlayerExpanded by remember { mutableStateOf(false) }
    var isSendingImage by remember { mutableStateOf(false) }

    LaunchedEffect(activeSubTab) {
        if (activeSubTab == YouTubeRoomSubTab.CHAT) {
            unreadChatCount = 0
        }
    }

    // Video Catalog state
    val videoCatalog = remember {
        mutableStateListOf<YouTubeVideoItem>().apply {
            addAll(INITIAL_YOUTUBE_CATALOG)
        }
    }

    // Active currently playing video
    var currentVideo by remember(initialVideoId) {
        val found = videoCatalog.find { it.id == initialVideoId }
        mutableStateOf(
            found ?: YouTubeVideoItem(
                id = initialVideoId.ifBlank { "dQw4w9WgXcQ" },
                title = roomTitle.ifBlank { "فيديو يوتيوب متزامن" },
                channelTitle = "سحابة Cloudflare",
                duration = "مباشر",
                viewCount = "متزامن",
                publishedTime = "الآن",
                thumbnailUrl = "https://img.youtube.com/vi/${initialVideoId.ifBlank { "dQw4w9WgXcQ" }}/hqdefault.jpg"
            )
        )
    }

    // Playback and Synchronization States
    var isPlaying by remember { mutableStateOf(true) }
    var videoVolume by remember { mutableFloatStateOf(1.0f) }
    var lastVolumeBeforeMute by remember { mutableFloatStateOf(1.0f) }
    var currentPositionSec by remember { mutableFloatStateOf(0f) }
    var totalDurationSec by remember { mutableFloatStateOf(100f) }
    val webViewRefHolder = remember { java.util.concurrent.atomic.AtomicReference<WebView?>(null) }
    val mediaPlayerRefHolder = remember { java.util.concurrent.atomic.AtomicReference<MediaPlayer?>(null) }
    val textureViewRefHolder = remember { java.util.concurrent.atomic.AtomicReference<TextureView?>(null) }
    var resolvedDirectStream by remember { mutableStateOf<YouTubeSearchEngine.ResolvedYouTubeStream?>(null) }
    var isResolvingStream by remember { mutableStateOf(false) }
    var useWebViewFallback by remember { mutableStateOf(false) }
    var isMediaPrepared by remember { mutableStateOf(false) }
    var pendingNativeSeekMs by remember { mutableIntStateOf(0) }
    var pendingInitialSeekSec by remember { mutableFloatStateOf(0f) }
    var isLocallyPausedByGuest by remember { mutableStateOf(false) }
    var activeTextureSurface by remember { mutableStateOf<Surface?>(null) }
    var isWebViewInteractive by remember { mutableStateOf(false) }
    var isRoomDisposed by remember { mutableStateOf(false) }
    var isWebViewMounted by remember { mutableStateOf(false) }
    var webViewCrashFallback by remember { mutableStateOf(false) }
    var hasJoinedZegoAudio by remember { mutableStateOf(false) }
    var lastRemoteSyncAppliedAt by remember { mutableLongStateOf(0L) }

    fun releaseNativeMediaPlayer() {
        isMediaPrepared = false
        val old = mediaPlayerRefHolder.getAndSet(null)
        if (old != null) {
            try { old.stop() } catch (_: Throwable) {}
            try { old.reset() } catch (_: Throwable) {}
            try { old.release() } catch (_: Throwable) {}
        }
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
        try {
            val wv = webViewRefHolder.get() ?: return
            if (wv.tag != "wv_destroyed" && wv.isAttachedToWindow) {
                wv.evaluateJavascript(js, null)
            }
        } catch (_: Throwable) {}
    }

    // Resolve direct stream whenever currentVideo.id changes
    LaunchedEffect(currentVideo.id) {
        val vid = currentVideo.id.trim()
        if (vid.isEmpty()) return@LaunchedEffect
        releaseNativeMediaPlayer()
        resolvedDirectStream = null
        useWebViewFallback = false
        isWebViewInteractive = false
        isResolvingStream = true
        val ytCookies = try {
            CookieManager.getInstance().getCookie("https://www.youtube.com")
        } catch (_: Throwable) {
            null
        }
        val stream = try {
            YouTubeSearchEngine.resolveDirectStreamUrl(vid, ytCookies)
        } catch (_: Throwable) {
            null
        }
        if (isRoomDisposed || currentVideo.id.trim() != vid) return@LaunchedEffect
        isResolvingStream = false
        if (stream != null) {
            resolvedDirectStream = stream
            useWebViewFallback = false
        } else {
            useWebViewFallback = true
        }
    }

    // Prepare native MediaPlayer once direct stream and TextureView Surface are ready
    LaunchedEffect(resolvedDirectStream, activeTextureSurface, useWebViewFallback) {
        val stream = resolvedDirectStream ?: return@LaunchedEffect
        val surface = activeTextureSurface ?: return@LaunchedEffect
        if (useWebViewFallback || isRoomDisposed || !surface.isValid) return@LaunchedEffect

        releaseNativeMediaPlayer()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                try {
                    setWakeMode(context.applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                } catch (_: Throwable) {}
                setSurface(surface)
                setDataSource(
                    context.applicationContext,
                    Uri.parse(stream.url),
                    mapOf("User-Agent" to stream.userAgent)
                )
                setOnVideoSizeChangedListener { _, vw, vh ->
                    textureViewRefHolder.get()?.let { tv ->
                        tv.post { updateTextureAspectRatio(tv, vw, vh) }
                    }
                }
                setOnPreparedListener { preparedMp ->
                    if (isRoomDisposed) {
                        try { preparedMp.release() } catch (_: Throwable) {}
                        return@setOnPreparedListener
                    }
                    isMediaPrepared = true
                    val durSec = preparedMp.duration / 1000f
                    if (durSec > 0f) totalDurationSec = durSec
                    val vol = videoVolume.coerceIn(0f, 1f)
                    try { preparedMp.setVolume(vol, vol) } catch (_: Throwable) {}
                    val initialSeekMs = maxOf(pendingNativeSeekMs, (pendingInitialSeekSec * 1000f).toInt())
                    if (initialSeekMs > 1200) {
                        try { preparedMp.seekTo(initialSeekMs) } catch (_: Throwable) {}
                        currentPositionSec = initialSeekMs / 1000f
                    }
                    pendingNativeSeekMs = 0
                    preparedMp.setOnSeekCompleteListener {
                        pendingInitialSeekSec = 0f
                    }
                    if (isPlaying) {
                        try { preparedMp.start() } catch (_: Throwable) {}
                    }
                }
                setOnCompletionListener {
                    isPlaying = false
                }
                setOnErrorListener { _, _, _ ->
                    releaseNativeMediaPlayer()
                    useWebViewFallback = true
                    true
                }
                prepareAsync()
            }
            mediaPlayerRefHolder.set(mp)
        } catch (_: Throwable) {
            releaseNativeMediaPlayer()
            useWebViewFallback = true
        }
    }

    // Keep native MediaPlayer play/pause state synced with isPlaying
    LaunchedEffect(isPlaying, isMediaPrepared, useWebViewFallback) {
        if (!useWebViewFallback && isMediaPrepared) {
            val mp = mediaPlayerRefHolder.get() ?: return@LaunchedEffect
            try {
                if (isPlaying && !mp.isPlaying) mp.start()
                else if (!isPlaying && mp.isPlaying) mp.pause()
            } catch (_: Throwable) {}
        }
    }

    // Poll native MediaPlayer progress for scrubber & room host heartbeat
    LaunchedEffect(isMediaPrepared, useWebViewFallback, resolvedDirectStream) {
        if (!useWebViewFallback && isMediaPrepared) {
            while (!isRoomDisposed && !useWebViewFallback && isMediaPrepared) {
                try {
                    val mp = mediaPlayerRefHolder.get()
                    if (mp != null) {
                        val durMs = mp.duration
                        val posMs = mp.currentPosition
                        if (durMs > 0) {
                            totalDurationSec = durMs / 1000f
                            val posSec = posMs / 1000f
                            if (pendingInitialSeekSec > 1.5f && posSec < pendingInitialSeekSec - 3f) {
                                try { mp.seekTo((pendingInitialSeekSec * 1000f).toInt()) } catch (_: Throwable) {}
                            } else {
                                if (pendingInitialSeekSec > 0f && kotlin.math.abs(posSec - pendingInitialSeekSec) <= 3f) {
                                    pendingInitialSeekSec = 0f
                                }
                                currentPositionSec = posSec.coerceIn(0f, totalDurationSec)
                            }
                        }
                    }
                } catch (_: Throwable) {}
                delay(350)
            }
        }
    }

    // Instant volume sync to player
    LaunchedEffect(videoVolume, isMediaPrepared, useWebViewFallback) {
        val volFloat = videoVolume.coerceIn(0f, 1f)
        if (!useWebViewFallback && isMediaPrepared) {
            try { mediaPlayerRefHolder.get()?.setVolume(volFloat, volFloat) } catch (_: Throwable) {}
        }
        val volInt = (volFloat * 100).toInt().coerceIn(0, 100)
        safeEvaluateJs("if (typeof setPlayerVolume === 'function') { setPlayerVolume($volInt); }")
    }

    // Search Bar & Exit Dialog States
    var searchQuery by remember { mutableStateOf("") }
    var isDropdownOpen by remember { mutableStateOf(false) }
    var isSearchModalOpen by remember { mutableStateOf(false) }
    var isSearchingRealYouTube by remember { mutableStateOf(false) }
    val liveSearchSuggestions = remember { mutableStateListOf<String>() }
    val realSearchResults = remember { mutableStateListOf<YouTubeVideoItem>() }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }

    // Walkie-Talkie Intercom State (Real Zego Engine + Loudspeaker)
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }
    var hasRequestedBtConnectThisSession by remember { mutableStateOf(false) }

    // Cameras Configuration & State: Small by default as requested!
    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf<CameraBoxSize>(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf<CameraBoxShape>(CameraBoxShape.ROUNDED) }

    // Dialog & Permission States
    var selectedUserForPermissions by remember { mutableStateOf<YouTubeRoomUser?>(null) }

    // Room Participants state (Real authentic users only)
    val roomUsers = remember {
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
                        canChangeVideo = isHost || isAppOwner
                    )
                )
            }
        }
    }

    val myMemberRecord = roomUsers.find { it.id == currentUserId }
    val hasPlaybackPermission = isHost || isAppOwner || (myMemberRecord?.canChangeVideo == true)

    // Keep local user's voice/camera flags synced in roomUsers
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

    // Live Room Chat Messages State
    val chatMessages = remember {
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
        role: String = "مشاهد",
        hasCam: Boolean? = null,
        isFront: Boolean? = null,
        isTalking: Boolean? = null
    ) {
        if (uId.isBlank() || uId.equals(currentUserId, ignoreCase = true) || uId == "server" || uId.startsWith("stealth_")) return
        val safeName = uName.ifBlank { "مشاهد" }
        val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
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
                isSpeaking = isTalking ?: prev.isSpeaking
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
                    canChangeVideo = role.contains("مضيف") || role.contains("مشرف")
                )
            )
        }
    }

    // REAL-TIME WEBSOCKET SYNCHRONIZATION CLIENT
    val syncSocket = remember(roomId) {
        YouTubeSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            onVideoChangeReceived = { vId, vTitle ->
                lastRemoteSyncAppliedAt = System.currentTimeMillis()
                val alreadyLoaded = currentVideo.id == vId
                currentVideo = YouTubeVideoItem(
                    id = vId,
                    title = vTitle.ifBlank { currentVideo.title.ifBlank { "فيديو يوتيوب متزامن" } },
                    channelTitle = "مشاهدة متزامنة",
                    duration = "مباشر",
                    viewCount = "متزامن",
                    publishedTime = "الآن",
                    thumbnailUrl = "https://img.youtube.com/vi/$vId/hqdefault.jpg"
                )
                if (!alreadyLoaded) {
                    isLocallyPausedByGuest = false
                    isPlaying = true
                    currentPositionSec = 0f
                    pendingNativeSeekMs = 0
                    pendingInitialSeekSec = 0f
                    applyVideoInWebView(vId, autoPlay = true, seekSec = 0f)
                }
            },
            onPlaybackStateReceived = { playState, pos ->
                lastRemoteSyncAppliedAt = System.currentTimeMillis()
                val allowSyncPlayPause = hasPlaybackPermission || !isLocallyPausedByGuest
                if (pos >= 0f && kotlin.math.abs(currentPositionSec - pos) > 1.8f) {
                    currentPositionSec = pos
                    pendingInitialSeekSec = pos
                    pendingNativeSeekMs = (pos * 1000f).toInt().coerceAtLeast(0)
                    if (!useWebViewFallback && resolvedDirectStream != null) {
                        if (isMediaPrepared) {
                            try {
                                mediaPlayerRefHolder.get()?.seekTo(pendingNativeSeekMs)
                                pendingNativeSeekMs = 0
                            } catch (_: Throwable) {}
                        }
                    } else {
                        safeEvaluateJs("if (typeof seekTo === 'function') { seekTo($pos); }")
                    }
                }
                if (allowSyncPlayPause) {
                    if (playState && !isPlaying) {
                        isPlaying = true
                        if (useWebViewFallback) {
                            safeEvaluateJs("if (typeof playVideo === 'function') { playVideo(); }")
                        }
                    } else if (!playState && isPlaying) {
                        isPlaying = false
                        if (useWebViewFallback) {
                            safeEvaluateJs("if (typeof pauseVideo === 'function') { pauseVideo(); }")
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
                } else {
                    chatMessages.add(newMsg.copy(id = uniqueId))
                }
                if (activeSubTab != YouTubeRoomSubTab.CHAT) {
                    unreadChatCount++
                }
            },
            onStateRequested = { client ->
                val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                client.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                if (isHost && !isStealthMode) {
                    client.broadcastVideoChange(currentVideo.id, currentVideo.title, currentPositionSec, isPlaying)
                    client.broadcastPlaybackState(isPlaying, currentPositionSec)
                }
            },
            onMemberActionReceived = { targetId, action ->
                if (targetId == currentUserId) {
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
                        "MUTE_CHAT" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                            Toast.makeText(context, "تم تقييد الدردشة لك من قبل المشرف 🚫", Toast.LENGTH_SHORT).show()
                        }
                        "UNMUTE_CHAT" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                            Toast.makeText(context, "تم السماح لك بالدردشة مرة أخرى 💬", Toast.LENGTH_SHORT).show()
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
                        "DEMOTE" -> {
                            val idx = roomUsers.indexOfFirst { it.id == currentUserId }
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
                        }
                    }
                }
            },
            onVoiceStateReceived = { uId, uName, isTalking ->
                upsertRemoteUser(uId = uId, uName = uName, isTalking = isTalking)
                if (isTalking && !hasJoinedZegoAudio && !isRoomDisposed) {
                    hasJoinedZegoAudio = true
                    try {
                        ZegoCallManager.joinWatchParty(
                            context.applicationContext,
                            "yt_room_${roomId.replace(Regex("[^a-zA-Z0-9_]"), "_").take(30)}",
                            currentUserId,
                            currentUserName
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
                } else {
                    upsertRemoteUser(uId = uId, uName = uName)
                }
            },
            onMemberHelloReceived = { uId, uName, role, hasCam, isFront, isTalking ->
                upsertRemoteUser(uId, uName, role, hasCam, isFront, isTalking)
            },
            onConnectionStateChanged = { connected ->
                isSyncConnected = connected
            }
        )
    }

    // REAL ZEGO WALKIE-TALKIE AUDIO ROOM INITIALIZATION ON DEMAND (never auto-init on entry)
    val zegoAudioRoomId = remember(roomId) { "yt_room_${roomId.replace(Regex("[^a-zA-Z0-9_]"), "_").take(30)}" }

    // Permission launchers
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            isCameraActive = true
            syncSocket.broadcastCameraState(true, isFrontCamera)
            Toast.makeText(context, "تم تفعيل الكاميرا 📹", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "يرجى منح إذن الكاميرا للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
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
                syncSocket.broadcastVoiceState(true)
                Toast.makeText(context, "تم تفعيل الميكروفون 🎙️", Toast.LENGTH_SHORT).show()
            }
        } else {
            isIntercomTalking = false
            Toast.makeText(context, "يرجى منح إذن الميكروفون للمتابعة 🔒", Toast.LENGTH_SHORT).show()
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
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

    fun toggleCameraWithPermission() {
        if (isCameraActive) {
            isCameraActive = false
            syncSocket.broadcastCameraState(false, isFrontCamera)
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) {
                isCameraActive = true
                syncSocket.broadcastCameraState(true, isFrontCamera)
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun setIntercomTalkingState(talk: Boolean) {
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

            if (!hasMicPerm || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtConnectPerm && !hasRequestedBtConnectThisSession)) {
                val needed = mutableListOf<String>()
                if (!hasMicPerm) needed.add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBtConnectPerm && !hasRequestedBtConnectThisSession) {
                    needed.add(Manifest.permission.BLUETOOTH_CONNECT)
                    hasRequestedBtConnectThisSession = true
                }
                audioPermissionLauncher.launch(needed.toTypedArray())
                return
            }

            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            } catch (_: Throwable) {}
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true)
        } else {
            isIntercomTalking = false
            if (hasJoinedZegoAudio) {
                try {
                    ZegoCallManager.stopPublishingAudio()
                } catch (_: Throwable) {}
            }
            syncSocket.broadcastVoiceState(false)
        }
    }

    fun toggleIntercomWithPermission() {
        setIntercomTalkingState(!isIntercomTalking)
    }

    // Connect WebSocket and fetch authoritative initial state (Zego is joined lazily only on voice use)
    LaunchedEffect(roomId, zegoAudioRoomId) {
        try {
            // Allow NavHost route transition to finish settling before attaching WebView surface
            delay(180)
            if (!isRoomDisposed) {
                isWebViewMounted = true
            }
            syncSocket.connect()
            YouTubeRoomManager.getRoomLatest(context.applicationContext, roomId) { latestRoom ->
                if (isRoomDisposed) return@getRoomLatest
                if (latestRoom != null) {
                    if (latestRoom.hostId.isNotBlank()) serverRoomHostId = latestRoom.hostId
                    if (latestRoom.hostName.isNotBlank()) serverRoomHostName = latestRoom.hostName
                    if (latestRoom.videoId.isNotBlank()) {
                        val changed = latestRoom.videoId != currentVideo.id
                        currentVideo = YouTubeVideoItem(
                            id = latestRoom.videoId,
                            title = latestRoom.currentVideoTitle.ifBlank { "فيديو يوتيوب متزامن" },
                            channelTitle = "مشاهدة متزامنة",
                            duration = "مباشر",
                            viewCount = "متزامن",
                            publishedTime = "الآن",
                            thumbnailUrl = latestRoom.thumbnailUrl.ifBlank { "https://img.youtube.com/vi/${latestRoom.videoId}/hqdefault.jpg" }
                        )
                        if (changed) {
                            lastRemoteSyncAppliedAt = System.currentTimeMillis()
                            applyVideoInWebView(latestRoom.videoId, autoPlay = isPlaying, seekSec = pendingInitialSeekSec)
                        }
                    }
                }
            }
            if (!isStealthMode && !isRoomDisposed) {
                delay(350)
                val myRole = roomUsers.find { it.id == currentUserId }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                syncSocket.broadcastMemberHello(myRole, isCameraActive, isFrontCamera, isIntercomTalking)
                if (isHost && (isMediaPrepared || currentPositionSec > 0f)) {
                    syncSocket.broadcastVideoChange(currentVideo.id, currentVideo.title, currentPositionSec, isPlaying)
                    syncSocket.broadcastPlaybackState(isPlaying, currentPositionSec)
                }
            }
        } catch (_: Throwable) {}
    }

    // Periodic Heartbeat Sync: Only active room Host synchronizes playhead every 5 seconds to prevent drift
    LaunchedEffect(isPlaying, isHost, isStealthMode) {
        if (isHost && !isStealthMode && isPlaying) {
            while (true) {
                delay(5000)
                if (isPlaying && !isRoomDisposed && (isMediaPrepared || useWebViewFallback)) {
                    syncSocket.broadcastPlaybackState(true, currentPositionSec)
                }
            }
        }
    }

    DisposableEffect(roomId, zegoAudioRoomId) {
        onDispose {
            isRoomDisposed = true
            releaseNativeMediaPlayer()
            try { activeTextureSurface?.release() } catch (_: Throwable) {}
            activeTextureSurface = null
            textureViewRefHolder.set(null)
            webViewRefHolder.set(null)
            try {
                syncSocket.disconnect()
            } catch (_: Throwable) {}
            if (hasJoinedZegoAudio || isIntercomTalking) {
                try {
                    ZegoCallManager.stopPublishingAudio()
                    ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                    RealVoipEngine.stopVoipSession(context.applicationContext)
                } catch (_: Throwable) {}
            }
        }
    }

    // Seeking & Playback Control Functions with TRUE ROOM SYNCHRONIZATION
    fun performSeek(targetSeconds: Float) {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "تقديم وتأخير الفيديو متاح لصاحب الغرفة أو من لديه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        val safeTarget = targetSeconds.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        currentPositionSec = safeTarget
        pendingInitialSeekSec = safeTarget
        if (!useWebViewFallback && resolvedDirectStream != null) {
            val ms = (safeTarget * 1000f).toInt().coerceAtLeast(0)
            if (isMediaPrepared) {
                try {
                    mediaPlayerRefHolder.get()?.seekTo(ms)
                    pendingInitialSeekSec = 0f
                } catch (_: Throwable) {}
            } else {
                pendingNativeSeekMs = ms
            }
        } else {
            safeEvaluateJs("if (typeof seekTo === 'function') { seekTo($safeTarget); }")
        }
        syncSocket.broadcastPlaybackState(isPlaying, safeTarget)
    }

    fun togglePlayback() {
        val nextPlay = !isPlaying
        if (!hasPlaybackPermission) {
            // Guest without room permission: pause/resume applies ONLY locally for this guest
            isLocallyPausedByGuest = !nextPlay
            isPlaying = nextPlay
            if (useWebViewFallback) {
                if (nextPlay) {
                    safeEvaluateJs("if (typeof playVideo === 'function') { playVideo(); }")
                } else {
                    safeEvaluateJs("if (typeof pauseVideo === 'function') { pauseVideo(); }")
                }
            }
            return
        }
        isLocallyPausedByGuest = false
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        isPlaying = nextPlay
        if (useWebViewFallback) {
            if (nextPlay) {
                safeEvaluateJs("if (typeof playVideo === 'function') { playVideo(); }")
            } else {
                safeEvaluateJs("if (typeof pauseVideo === 'function') { pauseVideo(); }")
            }
        }
        syncSocket.broadcastPlaybackState(nextPlay, currentPositionSec)
    }

    fun resyncRoomNow() {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (hasPlaybackPermission && !isStealthMode) {
            syncSocket.broadcastVideoChange(currentVideo.id, currentVideo.title, currentPositionSec, isPlaying)
            syncSocket.broadcastPlaybackState(isPlaying, currentPositionSec)
            Toast.makeText(context, "تم إرسال نبضة مزامنة لجميع الأعضاء ⚡", Toast.LENGTH_SHORT).show()
        } else {
            isLocallyPausedByGuest = false
            syncSocket.requestCurrentState()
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

    // Direct, Instant Video Change that IMMEDIATELY updates on Room Owner & All Users
    fun playSelectedVideo(video: YouTubeVideoItem) {
        if (!hasPlaybackPermission) {
            syncSocket.requestVideoChange(video.id, video.title)
            Toast.makeText(context, "تم إرسال طلب تغيير الفيديو للمضيف 📩", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanId = extractYouTubeVideoId(video.id) ?: video.id.trim()
        if (cleanId.isEmpty()) return
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        isLocallyPausedByGuest = false
        lastRemoteSyncAppliedAt = System.currentTimeMillis()
        currentVideo = video.copy(id = cleanId)
        isPlaying = true
        currentPositionSec = 0f
        pendingNativeSeekMs = 0
        pendingInitialSeekSec = 0f
        isSearchModalOpen = false
        isDropdownOpen = false

        applyVideoInWebView(cleanId, autoPlay = true, seekSec = 0f)

        // Broadcast to room owner and all participants
        YouTubeRoomManager.updateRoomVideo(context, roomId, cleanId, video.title)
        syncSocket.broadcastVideoChange(cleanId, video.title, 0f, true)
        syncSocket.broadcastPlaybackState(true, 0f)
        Toast.makeText(context, "جاري تشغيل: ${video.title.take(35)}... 🎬", Toast.LENGTH_SHORT).show()
    }

    // Live search suggestions
    LaunchedEffect(searchQuery) {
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
        CameraBoxShape.ROUNDED -> RoundedCornerShape(12.dp)
        CameraBoxShape.SQUARE -> RoundedCornerShape(2.dp)
        CameraBoxShape.CIRCLE -> CircleShape
    }

    // System phone Back button / gesture handling
    BackHandler {
        when {
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            selectedUserForPermissions != null -> selectedUserForPermissions = null
            isSearchModalOpen -> isSearchModalOpen = false
            isDropdownOpen -> isDropdownOpen = false
            activeSubTab != YouTubeRoomSubTab.PLAYER -> activeSubTab = YouTubeRoomSubTab.PLAYER
            else -> onBack()
        }
    }

    // Full RTL Root Layout
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val isDark = isAppInDarkTheme()
        val roomScreenBg = if (isDark) {
            DarkBg
        } else if (AppSettingsManager.bgThemeState.value == "default") {
            Color(0xFFF4F8FD)
        } else {
            getAppScreenBackground()
        }
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == YouTubeRoomSubTab.CHAT
        val isCompactSearchTyping = isKeyboardOpen && activeSubTab == YouTubeRoomSubTab.PLAYER
        val playerHeight by animateDpAsState(
            targetValue = when {
                isCompactChatTyping -> 108.dp
                isCompactSearchTyping -> 124.dp
                isPlayerExpanded -> 286.dp
                else -> 212.dp
            },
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
                    if (webViewCrashFallback) {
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
                                onClick = { webViewCrashFallback = false },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("إعادة تشغيل المشغل", fontFamily = TajawalFontFamily, color = Color.White)
                            }
                        }
                    } else if (!useWebViewFallback && (isResolvingStream || resolvedDirectStream != null)) {
                        // Layer 1: Native Direct-Stream TextureView + MediaPlayer (zero BotGuard / zero sign-in walls)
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
                                                    try { activeTextureSurface?.release() } catch (_: Throwable) {}
                                                    activeTextureSurface = Surface(st)
                                                    val mp = mediaPlayerRefHolder.get()
                                                    if (mp != null && isMediaPrepared) {
                                                        try { updateTextureAspectRatio(this@apply, mp.videoWidth, mp.videoHeight) } catch (_: Throwable) {}
                                                    }
                                                }
                                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                                    val mp = mediaPlayerRefHolder.get()
                                                    if (mp != null && isMediaPrepared) {
                                                        try { updateTextureAspectRatio(this@apply, mp.videoWidth, mp.videoHeight) } catch (_: Throwable) {}
                                                    }
                                                }
                                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                    try { activeTextureSurface?.release() } catch (_: Throwable) {}
                                                    activeTextureSurface = null
                                                    return true
                                                }
                                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                            }
                                        }
                                    },
                                    update = { tv ->
                                        textureViewRefHolder.set(tv)
                                        val mp = mediaPlayerRefHolder.get()
                                        if (mp != null && isMediaPrepared) {
                                            try { updateTextureAspectRatio(tv, mp.videoWidth, mp.videoHeight) } catch (_: Throwable) {}
                                        }
                                    },
                                    onRelease = { tv ->
                                        textureViewRefHolder.compareAndSet(tv, null)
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
                        fun buildNoCookiePlayerHtml(videoId: String, autoPlay: Boolean, volPercent: Int, startSec: Int): String {
                            val cleanId = videoId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16).ifBlank { "dQw4w9WgXcQ" }
                            val ap = if (autoPlay) 1 else 0
                            val v = volPercent.coerceIn(0, 100)
                            val safeStart = startSec.coerceAtLeast(0)
                            return """<!DOCTYPE html>
<html lang="ar"><head><meta charset="utf-8"><meta name="referrer" content="strict-origin-when-cross-origin"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>*{margin:0;padding:0;box-sizing:border-box}html,body,#wrap,#player,iframe{width:100%;height:100%;background:#000;border:none;overflow:hidden}</style>
</head><body><div id="wrap"><div id="player"></div></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player=null,isPlayerReady=false,currentVideoId='$cleanId',pendingVideoId=null,pendingSeek=${if (safeStart > 0) safeStart else "null"},pendingPlayState=${if (autoPlay) "true" else "false"},pendingVolume=$v;
function onYouTubeIframeAPIReady(){
  try{
    var initId=pendingVideoId||currentVideoId;currentVideoId=initId;
    player=new YT.Player('player',{host:'https://www.youtube-nocookie.com',height:'100%',width:'100%',videoId:initId,playerVars:{autoplay:$ap,controls:0,disablekb:1,fs:0,rel:0,playsinline:1,enablejsapi:1,iv_load_policy:3,start:$safeStart,origin:'https://www.youtube-nocookie.com',widget_referrer:'https://www.youtube-nocookie.com'},events:{
      onReady:function(e){isPlayerReady=true;try{e.target.setVolume(pendingVolume);if(pendingVolume>0)e.target.unMute();else e.target.mute();if(pendingVideoId&&pendingVideoId!==initId){e.target.loadVideoById({videoId:pendingVideoId,startSeconds:pendingSeek||0});pendingVideoId=null;pendingSeek=null;}else{if(pendingSeek!==null&&pendingSeek>0){e.target.seekTo(pendingSeek,true);pendingSeek=null;}if(pendingPlayState)e.target.playVideo();else e.target.pauseVideo();}}catch(err){}},
      onStateChange:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportState)window.AndroidBridge.reportState(e.data);},
      onError:function(e){if(window.AndroidBridge&&window.AndroidBridge.reportEmbedError)window.AndroidBridge.reportEmbedError(e&&e.data?e.data:0);}
    }});
    setInterval(function(){try{if(player&&typeof player.getCurrentTime==='function'){var c=player.getCurrentTime()||0,d=player.getDuration()||0;if(d>0&&window.AndroidBridge&&window.AndroidBridge.reportTime)window.AndroidBridge.reportTime(c,d);}}catch(e){}},350);
  }catch(e){if(window.AndroidBridge&&window.AndroidBridge.reportEmbedError)window.AndroidBridge.reportEmbedError(999);}
}
function playVideo(){pendingPlayState=true;try{if(player&&isPlayerReady)player.playVideo();}catch(e){}}
function pauseVideo(){pendingPlayState=false;try{if(player&&isPlayerReady)player.pauseVideo();}catch(e){}}
function seekTo(sec){pendingSeek=sec;try{if(player&&isPlayerReady){player.seekTo(sec,true);pendingSeek=null;}}catch(e){}}
function setPlayerVolume(v){pendingVolume=v;try{if(player){player.setVolume(v);if(v<=0)player.mute();else player.unMute();}}catch(e){}}
function loadVideoById(vid,ap,ss){if(!vid)return;currentVideoId=vid;pendingVideoId=vid;if(typeof ap==='boolean')pendingPlayState=ap;if(typeof ss==='number')pendingSeek=ss;try{if(player&&isPlayerReady&&typeof player.loadVideoById==='function'){player.loadVideoById({videoId:vid,startSeconds:ss||0});if(pendingPlayState)player.playVideo();else player.pauseVideo();pendingVideoId=null;pendingSeek=null;}}catch(e){}}
</script></body></html>"""
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidView(
                                factory = { ctx ->
                                    try {
                                        WebView(ctx).apply {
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
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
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
                                            webChromeClient = WebChromeClient()
                                            var fallbackWatchVideoId = ""
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                    val rawUrl = request?.url?.toString() ?: return true
                                                    val urlStr = rawUrl.lowercase()
                                                    // Never navigate to or prompt Google / YouTube login screens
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
                                                        val syncSeekOnWatch = maxOf(pendingInitialSeekSec, currentPositionSec).toInt().coerceAtLeast(0)
                                                        val watchShimJs = """
                                                            (function(){
                                                              try {
                                                                var s = document.getElementById('almahala-yt-shim') || document.createElement('style');
                                                                s.id = 'almahala-yt-shim';
                                                                s.textContent = 'ytm-mobile-topbar-renderer,ytm-mealbar-promo-renderer,ytm-consent-bump-v2-renderer,.mobile-topbar-header,#header-bar{display:none!important}body{background:#000!important}';
                                                                if (!s.parentNode) document.head.appendChild(s);
                                                                function getV(){ return document.querySelector('video'); }
                                                                window.playVideo = function(){ var v=getV(); if(v){ v.muted=false; v.play().catch(function(){}); } };
                                                                window.pauseVideo = function(){ var v=getV(); if(v) v.pause(); };
                                                                window.seekTo = function(sec){ var v=getV(); if(v && isFinite(sec)) v.currentTime=sec; };
                                                                window.setPlayerVolume = function(pct){ var v=getV(); if(v){ v.volume=Math.max(0,Math.min(1,pct/100)); v.muted=(pct<=0); } };
                                                                window.loadVideoById = function(vid){ if(vid && !location.href.includes(vid)) location.replace('https://m.youtube.com/watch?v='+encodeURIComponent(vid)+'&app=m'); };
                                                                var targetInitSec = $syncSeekOnWatch;
                                                                if(!window.__almahalaTimer){
                                                                  window.__almahalaTimer = setInterval(function(){
                                                                    var v = getV();
                                                                    if(v){
                                                                      if(targetInitSec > 2 && v.readyState >= 1 && Math.abs((v.currentTime||0) - targetInitSec) > 3){ v.currentTime = targetInitSec; targetInitSec = 0; }
                                                                      if(window.AndroidBridge){
                                                                        if(v.duration>0 && isFinite(v.duration) && window.AndroidBridge.reportTime) window.AndroidBridge.reportTime(v.currentTime||0, v.duration);
                                                                        if(window.AndroidBridge.reportState) window.AndroidBridge.reportState(v.paused ? 2 : 1);
                                                                      }
                                                                    }
                                                                  }, 350);
                                                                }
                                                                var v = getV();
                                                                if(v && ${if (isPlaying) "true" else "false"}){ v.play().catch(function(){}); }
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
                                                    webViewCrashFallback = true
                                                    return true
                                                }
                                            }
                                            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                                            addJavascriptInterface(
                                                object {
                                                    @JavascriptInterface
                                                    fun reportTime(curr: Float, dur: Float) {
                                                        mainHandler.post {
                                                            if (pendingInitialSeekSec > 2f && curr < pendingInitialSeekSec - 3f) {
                                                                safeEvaluateJs("if (typeof seekTo === 'function') { seekTo($pendingInitialSeekSec); }")
                                                            } else {
                                                                if (pendingInitialSeekSec > 0f && kotlin.math.abs(curr - pendingInitialSeekSec) <= 3f) {
                                                                    pendingInitialSeekSec = 0f
                                                                }
                                                                currentPositionSec = curr
                                                            }
                                                            if (dur > 0f) totalDurationSec = dur
                                                        }
                                                    }

                                                    @JavascriptInterface
                                                    fun reportState(state: Int) {
                                                        mainHandler.post {
                                                            if (System.currentTimeMillis() - lastRemoteSyncAppliedAt < 900L) return@post
                                                            if (state == 1) isPlaying = true
                                                            else if (state == 2) isPlaying = false
                                                        }
                                                    }

                                                    @JavascriptInterface
                                                    fun reportEmbedError(code: Int) {
                                                        mainHandler.post {
                                                            val activeId = currentVideo.id.ifBlank { "dQw4w9WgXcQ" }
                                                            if (fallbackWatchVideoId != activeId) {
                                                                fallbackWatchVideoId = activeId
                                                                loadUrl("https://m.youtube.com/watch?v=${Uri.encode(activeId)}&app=m")
                                                            }
                                                        }
                                                    }
                                                },
                                                "AndroidBridge"
                                            )

                                            val initialId = currentVideo.id.ifBlank { "dQw4w9WgXcQ" }
                                            val initialVolPercent = (videoVolume * 100).toInt()
                                            val initialStartSec = maxOf(pendingInitialSeekSec, currentPositionSec).toInt().coerceAtLeast(0)
                                            webViewRefHolder.set(this)
                                            loadDataWithBaseURL(
                                                "https://www.youtube-nocookie.com",
                                                buildNoCookiePlayerHtml(initialId, isPlaying, initialVolPercent, initialStartSec),
                                                "text/html",
                                                "utf-8",
                                                "https://www.youtube-nocookie.com"
                                            )
                                        }
                                    } catch (_: Throwable) {
                                        android.view.View(ctx).apply {
                                            setBackgroundColor(android.graphics.Color.BLACK)
                                        }
                                    }
                                },
                                update = { webView ->
                                    if (!isRoomDisposed && webView is WebView && webView.tag != "wv_destroyed") {
                                        webViewRefHolder.set(webView)
                                    }
                                },
                                onRelease = { view ->
                                    try {
                                        if (view is WebView) {
                                            webViewRefHolder.compareAndSet(view, null)
                                            if (view.tag != "wv_destroyed") {
                                                view.tag = "wv_destroyed"
                                                view.stopLoading()
                                                view.onPause()
                                                view.loadUrl("about:blank")
                                                (view.parent as? ViewGroup)?.removeView(view)
                                                view.removeAllViews()
                                                view.destroy()
                                            }
                                        }
                                    } catch (_: Throwable) {}
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                // ====================================================
                // 2. MODERN CIRCULAR MEDIA CONSOLE & SCRUBBER DECK (GamesRoom Blue Theme)
                // ====================================================
                AnimatedVisibility(visible = !isCompactChatTyping && !isCompactSearchTyping) {
                    Column {
                        Spacer(modifier = Modifier.height(7.dp))
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = if (isDark) DarkSurface else Color.White,
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                            shadowElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                // Top Tier: Full Timeline Slider for authorized users; Timestamps only for guests without permission
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = if (hasPlaybackPermission) Arrangement.spacedBy(8.dp) else Arrangement.SpaceBetween
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.4f) else Color(0xFFEEF5FF)
                                    ) {
                                        Text(
                                            text = formatTime(currentPositionSec),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.SansSerif,
                                            color = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (hasPlaybackPermission) {
                                        Slider(
                                            value = currentPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)),
                                            onValueChange = { currentPositionSec = it },
                                            onValueChangeFinished = { performSeek(currentPositionSec) },
                                            valueRange = 0f..totalDurationSec.coerceAtLeast(1f),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(22.dp),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFF2563EB),
                                                activeTrackColor = Color(0xFF2563EB),
                                                inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
                                            )
                                        )
                                    } else {
                                        Text(
                                            text = if (isLocallyPausedByGuest) "متوقف لديك مؤقتاً" else "بث متزامن مباشر ⚡",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (isDark) DarkSurfaceVariant else Color(0xFFEEF5FF)
                                    ) {
                                        Text(
                                            text = formatTime(totalDurationSec),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.SansSerif,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF1E3A8A),
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                // Bottom Tier: Modern Circular Media Transport Controls (Consistent App Blue Theme)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    // Expand / Compact Cinema Player Orb
                                    Surface(
                                        onClick = { isPlayerExpanded = !isPlayerExpanded },
                                        shape = CircleShape,
                                        color = if (isPlayerExpanded) {
                                            if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.55f) else Color(0xFFDBEAFE)
                                        } else {
                                            if (isDark) DarkSurfaceVariant else Color(0xFFEEF5FF)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (isPlayerExpanded) Color(0xFF2563EB).copy(alpha = 0.55f) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))
                                        ),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (isPlayerExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                                contentDescription = "حجم المشغل",
                                                tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    // Centered Circular Transport Cluster (Seek -10s/+10s hidden for guests without permission)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        if (hasPlaybackPermission) {
                                            // Rewind 10s Circular Tonal Orb
                                            Surface(
                                                onClick = { performSeek(currentPositionSec - 10f) },
                                                shape = CircleShape,
                                                color = if (isDark) DarkSurfaceVariant else Color(0xFFEEF5FF),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                                modifier = Modifier.size(38.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.Replay10,
                                                        contentDescription = "ترجيع 10 ثواني",
                                                        tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }

                                        // Hero Play / Pause App-Blue Gradient Orb (For guests without permission, pauses locally only)
                                        Surface(
                                            onClick = { togglePlayback() },
                                            shape = CircleShape,
                                            color = Color.Transparent,
                                            shadowElevation = 4.dp,
                                            modifier = Modifier.size(46.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.linearGradient(
                                                            listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
                                                        ),
                                                        CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                    contentDescription = if (isPlaying) "إيقاف" else "تشغيل",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }

                                        if (hasPlaybackPermission) {
                                            // Forward 10s Circular Tonal Orb
                                            Surface(
                                                onClick = { performSeek(currentPositionSec + 10f) },
                                                shape = CircleShape,
                                                color = if (isDark) DarkSurfaceVariant else Color(0xFFEEF5FF),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                                modifier = Modifier.size(38.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.Forward10,
                                                        contentDescription = "تقديم 10 ثواني",
                                                        tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Mute / Unmute Audio Circular Orb
                                    Surface(
                                        onClick = {
                                            if (videoVolume > 0f) {
                                                lastVolumeBeforeMute = videoVolume
                                                videoVolume = 0f
                                            } else {
                                                videoVolume = if (lastVolumeBeforeMute > 0.05f) lastVolumeBeforeMute else 1.0f
                                            }
                                        },
                                        shape = CircleShape,
                                        color = if (videoVolume <= 0f) {
                                            if (isDark) DarkSurfaceVariant else Color(0xFFF1F5F9)
                                        } else {
                                            if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEEF5FF)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (videoVolume <= 0f) (if (isDark) DarkBorder else Color(0xFFCBD5E1)) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))
                                        ),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (videoVolume <= 0f) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                                contentDescription = "صوت الفيديو",
                                                tint = if (videoVolume <= 0f) (if (isDark) DarkTextSecondary else Color(0xFF64748B)) else Color(0xFF2563EB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ====================================================
                // 3. FLOATING MODERN SEGMENTED DOCK (Hidden while keyboard is open in Chat)
                // ====================================================
                AnimatedVisibility(visible = !isCompactChatTyping) {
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
                                // Modern Sleek Search Bar
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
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
                                                    if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF),
                                                    CircleShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Search,
                                                contentDescription = null,
                                                tint = Color(0xFF2563EB),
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
                                                        text = "ابحث عن أي فيديو في يوتيوب...",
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
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "مسح",
                                                    tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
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
                                                            listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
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

                                // Quick Topic Discovery Pills (Modern Rounded Capsules)
                                if (liveSearchSuggestions.isEmpty()) {
                                    val quickTopics = listOf("قرآن كريم", "وثائقيات", "كرة قدم", "تقنية", "ألعاب", "طبيعة 4K")
                                    LazyRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        items(quickTopics) { topic ->
                                            val isSelectedTopic = searchQuery.trim() == topic
                                            Surface(
                                                onClick = { executeSearch(topic) },
                                                shape = RoundedCornerShape(50),
                                                color = if (isSelectedTopic) {
                                                    Color(0xFF2563EB)
                                                } else if (isDark) DarkSurface else Color.White,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isSelectedTopic) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                                ),
                                                shadowElevation = 0.5.dp
                                            ) {
                                                Text(
                                                    text = topic,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isSelectedTopic) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF1E3A8A)),
                                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Live Suggestions Chips (if user is typing)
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

                                // Modern Video Suggestion Cards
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
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(chatMessages.distinctBy { it.id }, key = { it.id }) { msg ->
                                        if (msg.sender == "النظام") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isDark) Color(0xFF131B2E) else Color(0xFFEEF5FF),
                                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE))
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
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF1E3A8A)
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                                // In RTL: Arrangement.Start is RIGHT (Current user), Arrangement.End is LEFT (Other users)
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
                                                            if (isDark) DarkBorder else Color(0xFFDBEAFE)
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
                                                    if (!isChatMuted) {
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
                                        val isChatMuted = myUser?.isMutedChat == true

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
                                                    if (!isChatMuted) {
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
                                                    text = if (isChatMuted) "تم تقييد الدردشة لك 🔇" else "اكتب رسالة...",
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
                                                    if (text.isNotEmpty() && !isChatMuted) {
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
                                        AnimatedVisibility(visible = chatInputText.trim().isNotEmpty()) {
                                            Surface(
                                                onClick = {
                                                    val text = chatInputText.trim()
                                                    if (text.isNotEmpty() && !isChatMuted) {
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

                        // ----------------------------------------------------
                        // 4C. CAMERAS SUB-VIEW (حاوية الكاميرات المستقلة الحرة لمربعات الكاميرات فقط بدون أي أشرطة أو عناوين)
                        // ----------------------------------------------------
                        YouTubeRoomSubTab.CAMERAS -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopStart
                            ) {
                                // Side-by-side Free Cameras Grid / Row (كامرة بجانب كامرة بدون عزل أو شروحات)
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // 1. Local User's Camera Box (Small 92dp)
                                    item {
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
                                                .clickable {
                                                    if (isCameraActive) {
                                                        // Clicking camera flips between front and back camera
                                                        isFrontCamera = !isFrontCamera
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        syncSocket.broadcastCameraState(true, isFrontCamera)
                                                        Toast.makeText(
                                                            context,
                                                            if (isFrontCamera) "تحويل إلى الكاميرا الأمامية 🤳" else "تحويل إلى الكاميرا الخلفية 📸",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    } else {
                                                        toggleCameraWithPermission()
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isCameraActive) {
                                                key(isFrontCamera) {
                                                    AndroidView(
                                                        factory = { ctx ->
                                                            TextureView(ctx).apply {
                                                                val camHelper = RoomCameraHelper(ctx)
                                                                camHelper.startCamera(this, front = isFrontCamera)
                                                                this.tag = camHelper
                                                            }
                                                        },
                                                        onRelease = { view ->
                                                            (view.tag as? RoomCameraHelper)?.closeCamera()
                                                        },
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }

                                                // Top-Start: Direct ON/OFF Button inside the box (زر إطفاء وتشغيل داخل المربع)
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

                                                // Top-End: Flip indicator/button (تبديل أمامية / خلفية)
                                                IconButton(
                                                    onClick = {
                                                        isFrontCamera = !isFrontCamera
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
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
                                                // When Camera is OFF: Sleek ON Button right inside the box
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                                    modifier = Modifier.padding(4.dp)
                                                ) {
                                                    Surface(
                                                        onClick = { toggleCameraWithPermission() },
                                                        shape = CircleShape,
                                                        color = Color.Transparent,
                                                        shadowElevation = 4.dp,
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .background(
                                                                    Brush.linearGradient(listOf(Color(0xFF10B981), Color(0xFF059669))),
                                                                    CircleShape
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Videocam,
                                                                contentDescription = "تشغيل الكاميرا",
                                                                tint = Color.White,
                                                                modifier = Modifier.size(17.dp)
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = "تشغيل الكاميرا",
                                                        fontSize = 9.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF334155)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // 2. All Other Room Participants' Cameras Side-by-Side (Free Row)
                                    items(
                                        roomUsers.filter { !it.id.equals(currentUserId, ignoreCase = true) }.distinctBy { it.id.lowercase() },
                                        key = { it.id.lowercase() }
                                    ) { participant ->
                                        Box(
                                            modifier = Modifier
                                                .size(cameraBoxSize.sizeDp)
                                                .clip(activeBoxShape)
                                                .background(if (participant.hasCameraActive) Color(0xFF0F172A) else Color(0xFFF8FAFC))
                                                .border(
                                                    2.dp,
                                                    if (participant.isSpeaking) Color(0xFF10B981) else if (participant.hasCameraActive) Color(0xFF38BDF8) else Color(0xFFE2E8F0),
                                                    activeBoxShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (participant.hasCameraActive) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(
                                                            Brush.linearGradient(
                                                                listOf(Color(0xFF1E293B), Color(0xFF0F172A))
                                                            )
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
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
                                                    // Live dot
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

                                            // Name Tag at bottom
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
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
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
                                                            val text = "مرحباً يا ${user.name}! 👋"
                                                            chatMessages.add(YouTubeChatMessage("ytm_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}", currentUserName, text, "الآن", true))
                                                            syncSocket.broadcastChatMessage(text)
                                                            selectedUserForPermissions = null
                                                            Toast.makeText(context, "تم إرسال التحية بنجاح", Toast.LENGTH_SHORT).show()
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
                                                    videoVolume = newVol
                                                    val volInt = (newVol * 100).toInt().coerceIn(0, 100)
                                                    safeEvaluateJs("if (typeof setPlayerVolume === 'function') { setPlayerVolume($volInt); }")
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

                                // 3. Professional Walkie-Talkie Audio Settings Card (إعدادات صوت الهوكي توكي الاحترافية)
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
                                                text = "إعدادات صوت الهوكي توكي الاحترافية 🎙️",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }

                                        // AI Noise Suppression Switch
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

                                        // Echo Cancellation Switch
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

                                        // Auto Gain Control Switch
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

                                        // Loudspeaker Routing Switch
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

                                        // Push-To-Talk vs Open Mic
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

                                        // Mic Sensitivity Slider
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

                                // 4. Camera Settings Card (ضبط الكاميرات والبث المرئي)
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

                                        // Camera toggle & flip buttons
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                onClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    toggleCameraWithPermission()
                                                },
                                                shape = RoundedCornerShape(13.dp),
                                                color = Color.Transparent,
                                                shadowElevation = 2.dp,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(42.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(
                                                            Brush.horizontalGradient(
                                                                if (isCameraActive) listOf(Color(0xFFEF4444), Color(0xFFDC2626))
                                                                else listOf(Color(0xFF10B981), Color(0xFF059669))
                                                            ),
                                                            RoundedCornerShape(13.dp)
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Row(
                                                        horizontalArrangement = Arrangement.Center,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(
                                                            imageVector = if (isCameraActive) Icons.Default.VideocamOff else Icons.Default.Videocam,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = if (isCameraActive) "إيقاف كاميرتي" else "فتح كاميرتي",
                                                            fontSize = 11.5.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White
                                                        )
                                                    }
                                                }
                                            }

                                            Surface(
                                                onClick = {
                                                    if (isCameraActive) {
                                                        isFrontCamera = !isFrontCamera
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        syncSocket.broadcastCameraState(true, isFrontCamera)
                                                        Toast.makeText(context, if (isFrontCamera) "كاميرا أمامية 🤳" else "كاميرا خلفية 📸", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, "يرجى فتح الكاميرا أولاً", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                                shape = RoundedCornerShape(13.dp),
                                                color = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(42.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxSize(),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.FlipCameraAndroid,
                                                        contentDescription = null,
                                                        tint = if (isDark) DarkTextPrimary else Color(0xFF334155),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = if (isFrontCamera) "أمامية 🤳" else "خلفية 📸",
                                                        fontSize = 11.5.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF334155)
                                                    )
                                                }
                                            }
                                        }

                                        // Camera box shape switcher
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "شكل إطار الكاميرات:",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                CameraBoxShape.values().forEach { shape ->
                                                    val isShapeSelected = cameraBoxShape == shape
                                                    Surface(
                                                        onClick = { cameraBoxShape = shape },
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)),
                                                        border = BorderStroke(1.dp, if (isShapeSelected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0)))
                                                    ) {
                                                        Text(
                                                            text = when (shape) {
                                                                CameraBoxShape.ROUNDED -> "حواف ناعمة"
                                                                CameraBoxShape.SQUARE -> "مربع"
                                                                CameraBoxShape.CIRCLE -> "دائري"
                                                            },
                                                            fontSize = 10.sp,
                                                            fontWeight = if (isShapeSelected) FontWeight.Bold else FontWeight.Medium,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isShapeSelected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 5. Exit Room Action Card (زر مغادرة / إنهاء الغرفة في حاوية الضبط)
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
                                                        text = if (isHost) "إنهاء الغرفة وإغلاقها للجميع 🚪" else "مغادرة الغرفة الآن 🚪",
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

            // Real YouTube Search Results Modal
            if (isSearchModalOpen) {
                val isModalDark = isAppInDarkTheme()
                Dialog(
                    onDismissRequest = { isSearchModalOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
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

                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        "ابحث في يوتيوب...",
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isModalDark) DarkTextSecondary else Color(0xFF64748B)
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
                                    color = if (isModalDark) DarkTextPrimary else Color(0xFF0F172A),
                                    fontWeight = FontWeight.Medium
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = if (isModalDark) DarkTextPrimary else Color(0xFF0F172A),
                                    unfocusedTextColor = if (isModalDark) DarkTextPrimary else Color(0xFF0F172A),
                                    focusedContainerColor = if (isModalDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                    unfocusedContainerColor = if (isModalDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                    focusedBorderColor = Color(0xFF2563EB),
                                    unfocusedBorderColor = if (isModalDark) DarkBorder else Color(0xFFCBD5E1)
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
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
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
                                        if (isHost) {
                                            YouTubeRoomManager.deleteRoomLocally(context, roomId)
                                        }
                                        syncSocket.disconnect()
                                        if (hasJoinedZegoAudio || isIntercomTalking) {
                                            try {
                                                ZegoCallManager.stopPublishingAudio()
                                                ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                                            } catch (_: Throwable) {}
                                        }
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
                                        text = "نعم",
                                        fontSize = 13.sp,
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
private fun YouTubeDockIconButton(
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
private fun PlaybackControlButton(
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
                uncheckedTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
            )
        )
    }
}

