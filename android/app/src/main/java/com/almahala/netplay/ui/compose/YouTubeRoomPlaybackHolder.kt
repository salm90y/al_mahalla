package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.YouTubePlaybackService
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * WebView subclass that keeps HTML5 audio and YouTube IFrame JS timers active
 * when the room goes to background or the Activity loses window visibility.
 */
class BackgroundKeepAliveWebView(context: Context) : WebView(context) {
    @Volatile
    var keepAliveInBackground: Boolean = true

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveInBackground && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}

/**
 * Retained Watch-Party YouTube Playback Controller.
 * Survives background/foreground transitions, rotation, tab switches, and recompositions
 * without tearing down or re-preparing ExoPlayer / WebView until explicit room exit.
 */
object YouTubeRoomPlaybackHolder {
    private const val TAG = "YouTubePlaybackHolder"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val pcmExecutor = Executors.newSingleThreadExecutor()
    private val queuedPcmChunks = AtomicInteger(0)

    var activeRoomId by mutableStateOf("")
        private set
    var activeRoomTitle by mutableStateOf("")
        private set
    var currentVideo by mutableStateOf(
        YouTubeVideoItem(
            id = "",
            title = "بانتظار اختيار فيديو",
            channelTitle = "الغرفة فارغة",
            duration = "",
            viewCount = "",
            publishedTime = "",
            thumbnailUrl = ""
        )
    )
        private set

    var resolvedDirectStream by mutableStateOf<YouTubeSearchEngine.ResolvedYouTubeStream?>(null)
        private set
    var isResolvingStream by mutableStateOf(false)
        private set
    var useWebViewFallback by mutableStateOf(false)
        private set
    var webViewCrashFallback by mutableStateOf(false)
    var isMediaPrepared by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var userVolume by mutableFloatStateOf(1.0f)
        private set
    var currentPositionSec by mutableFloatStateOf(0f)
        private set
    var totalDurationSec by mutableFloatStateOf(100f)
        private set
    @Volatile private var hasMeasuredDuration = false
    var pendingSeekSec by mutableFloatStateOf(0f)
    var lastVideoSizeWidth by mutableIntStateOf(0)
        private set
    var lastVideoSizeHeight by mutableIntStateOf(0)
        private set
    var fullscreenFillMode by mutableStateOf(true)
        private set
    var availableVideoHeights by mutableStateOf<List<Int>>(emptyList())
        private set
    var selectedQualityHeight by mutableIntStateOf(0)
        private set

    fun getEffectiveQualityOptions(): List<Int> {
        return if (availableVideoHeights.isNotEmpty()) {
            availableVideoHeights
        } else if (useWebViewFallback || currentVideo.id.isNotBlank()) {
            listOf(1080, 720, 480, 360, 240)
        } else {
            emptyList()
        }
    }

    fun selectVideoQuality(heightPx: Int) {
        val safeH = heightPx.coerceAtLeast(0)
        selectedQualityHeight = safeH
        try {
            val player = exoPlayer
            if (player != null) {
                val builder = player.trackSelectionParameters.buildUpon()
                if (safeH <= 0) {
                    builder.clearVideoSizeConstraints()
                    builder.setForceHighestSupportedBitrate(false)
                } else {
                    builder.setMaxVideoSize(Int.MAX_VALUE, safeH)
                    builder.setMinVideoSize(0, (safeH * 0.65f).toInt().coerceAtLeast(0))
                    builder.setForceHighestSupportedBitrate(true)
                }
                player.trackSelectionParameters = builder.build()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "selectVideoQuality exo warning: ${t.message}")
        }
        val ytLevel = when {
            safeH >= 2160 -> "hd2160"
            safeH >= 1440 -> "hd1440"
            safeH >= 1080 -> "hd1080"
            safeH >= 720 -> "hd720"
            safeH >= 480 -> "large"
            safeH >= 360 -> "medium"
            safeH > 0 -> "small"
            else -> "default"
        }
        evaluateJsInRetainedWebView("if (typeof setQualityLevel === 'function') { setQualityLevel('$ytLevel'); }")
    }

    // Room video audio sharing states
    var shareVideoAudioEnabled by mutableStateOf(false)
        private set
    var isRemoteVideoAudioShared by mutableStateOf(false)
        private set
    var isHostForCurrentRoom by mutableStateOf(false)
        private set

    private var exoPlayer: ExoPlayer? = null
    private var retainedWebView: BackgroundKeepAliveWebView? = null
    @Volatile var lastLoadedWebViewVideoId: String = ""
    private var currentTextureView: TextureView? = null
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var currentVideoSurface: Surface? = null
    private var surfaceBoundPlayer: ExoPlayer? = null
    private var resolveJob: Job? = null
    private var progressJob: Job? = null
    private var audioFocusRequest: Any? = null
    private var appContextRef: Context? = null
    private var wasPlayingBeforeVoipCall = false
    private val pcmChunkPendingBuffer = ByteArrayOutputStream(8192)
    @Volatile private var pcmSampleRate = 44100
    @Volatile private var pcmChannelCount = 2
    @Volatile private var pcmEncoding = C.ENCODING_PCM_16BIT
    @Volatile private var fallbackProxyAttemptedForId = ""
    @Volatile private var isReleasedExplicitly = false
    @Volatile var lastLocalControlAtMs: Long = 0L
        private set
    @Volatile var isApplyingRemoteState: Boolean = false
        private set
    @Volatile private var remoteApplyGeneration: Long = 0L
    @Volatile var onPlayerReadyOrUnbuffered: (() -> Unit)? = null
    @Volatile var liveMasterStateProvider: (() -> Triple<Boolean, Float, Boolean>)? = null
    @Volatile private var hasHeldNativeAudioFocus = false
    var actualWebViewPlayerState by mutableIntStateOf(-1)
        private set
    var isWebPlayerReady by mutableStateOf(false)
        private set
    @Volatile var lastWebViewStateReportedAtMs: Long = 0L
        private set
    @Volatile var lastSeekIssuedAtMs: Long = 0L
        private set
    @Volatile var lastPlayCommandAtMs: Long = 0L
        private set
    @Volatile var lastVideoLoadedAtMs: Long = 0L
        private set
    private var lastPendingSeekRetryMs = 0L
    private var pendingSeekRetryCount = 0

    private val voipHookInstalled = AtomicBoolean(false)

    fun isBufferingNow(): Boolean {
        if (isResolvingStream) return true
        val player = exoPlayer
        if (!useWebViewFallback && player != null) {
            return try {
                player.playbackState == Player.STATE_BUFFERING
            } catch (_: Throwable) {
                false
            }
        }
        if (useWebViewFallback) {
            return actualWebViewPlayerState == 3
        }
        return false
    }

    fun applyRemoteState(holdDurationMs: Long = 1100L, block: () -> Unit) {
        val gen = ++remoteApplyGeneration
        isApplyingRemoteState = true
        try {
            block()
        } finally {
            mainHandler.postDelayed({
                if (remoteApplyGeneration == gen) {
                    isApplyingRemoteState = false
                }
            }, holdDurationMs.coerceIn(150L, 2000L))
        }
    }

    private fun installVoipCallHookIfNeeded() {
        if (!voipHookInstalled.compareAndSet(false, true)) return
        RealVoipEngine.onVoipCallSessionStateChanged = { callActive ->
            mainHandler.post {
                val ctx = appContextRef ?: return@post
                if (callActive) {
                    if (activeRoomId.isNotBlank() && isPlaying) {
                        wasPlayingBeforeVoipCall = true
                        setPlaybackPlaying(ctx, false, fromSystemInterrupt = true)
                    }
                    abandonMediaAudioFocus(ctx)
                } else {
                    if (wasPlayingBeforeVoipCall && activeRoomId.isNotBlank()) {
                        wasPlayingBeforeVoipCall = false
                        setPlaybackPlaying(ctx, true, fromSystemInterrupt = true)
                    }
                }
            }
        }
    }

    private fun mutableIntStateOf(initial: Int) = androidx.compose.runtime.mutableIntStateOf(initial)

    fun isHoldingRoom(roomId: String): Boolean {
        return activeRoomId == roomId && !isReleasedExplicitly
    }

    fun ensureRoomSession(context: Context, roomId: String, roomTitle: String, isHost: Boolean) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        installVoipCallHookIfNeeded()
        if (activeRoomId.isNotBlank() && activeRoomId != roomId) {
            releaseRoom(appCtx, activeRoomId)
        }
        isReleasedExplicitly = false
        activeRoomId = roomId
        if (roomTitle.isNotBlank()) activeRoomTitle = roomTitle
        isHostForCurrentRoom = isHost
        if (isHost && shareVideoAudioEnabled) {
            ZegoCallManager.setWatchPartyVideoAudioBroadcast(true)
        }
    }

    fun updateHostRole(isHost: Boolean) {
        isHostForCurrentRoom = isHost
        applyEffectivePlayerVolume()
    }

    fun applyRemoteVideoAudioShared(shared: Boolean) {
        if (isRemoteVideoAudioShared == shared) return
        isRemoteVideoAudioShared = shared
        applyEffectivePlayerVolume()
    }

    fun setShareVideoAudio(enabled: Boolean): Boolean {
        if (enabled && (useWebViewFallback || resolvedDirectStream == null)) {
            shareVideoAudioEnabled = false
            ZegoCallManager.setWatchPartyVideoAudioBroadcast(false)
            return false
        }
        shareVideoAudioEnabled = enabled
        ZegoCallManager.setWatchPartyVideoAudioBroadcast(enabled)
        return true
    }

    init {
        ZegoCallManager.registerMediaDuckListener {
            try { applyEffectivePlayerVolume() } catch (_: Throwable) {}
        }
    }

    fun getEffectiveLocalVolume(): Float {
        if (!isHostForCurrentRoom && isRemoteVideoAudioShared) return 0f
        return (userVolume.coerceIn(0f, 1f) * ZegoCallManager.mediaDuckFactorState.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }

    fun applyUserVolume(volume: Float) {
        userVolume = volume.coerceIn(0f, 1f)
        applyEffectivePlayerVolume()
    }

    private fun applyEffectivePlayerVolume() {
        val eff = getEffectiveLocalVolume()
        try {
            exoPlayer?.volume = eff
        } catch (_: Throwable) {}
        val volInt = (eff * 100f).toInt().coerceIn(0, 100)
        evaluateJsInRetainedWebView("if (typeof setPlayerVolume === 'function') { setPlayerVolume($volInt); }")
    }

    private fun requestMediaAudioFocus(context: Context) {
        try {
            if (RealVoipEngine.isSessionActive()) return
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val existing = audioFocusRequest as? AudioFocusRequest
                if (existing != null) {
                    am.requestAudioFocus(existing)
                    return
                }
                val attrs = AndroidAudioAttributes.Builder()
                    .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                    .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener { focusChange ->
                        when (focusChange) {
                            AudioManager.AUDIOFOCUS_LOSS -> {
                                // Only pause on permanent loss if another call/media takes over
                                if (RealVoipEngine.isSessionActive()) {
                                    appContextRef?.let { setPlaybackPlaying(it, false, fromSystemInterrupt = true) }
                                }
                            }
                            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                                try { exoPlayer?.volume = (getEffectiveLocalVolume() * 0.35f) } catch (_: Throwable) {}
                            }
                            AudioManager.AUDIOFOCUS_GAIN -> {
                                applyEffectivePlayerVolume()
                            }
                        }
                    }
                    .build()
                audioFocusRequest = req
                val res = am.requestAudioFocus(req)
                hasHeldNativeAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            } else {
                @Suppress("DEPRECATION")
                val res = am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                hasHeldNativeAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "requestMediaAudioFocus warning: ${e.message}")
        }
    }

    private fun abandonMediaAudioFocus(context: Context) {
        if (!hasHeldNativeAudioFocus && audioFocusRequest == null) return
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {
        } finally {
            hasHeldNativeAudioFocus = false
        }
    }

    fun prewarmVideo(context: Context, videoId: String) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return
        val appCtx = context.applicationContext ?: context
        scope.launch(Dispatchers.IO) {
            try {
                val ytCookies = try {
                    CookieManager.getInstance().getCookie("https://www.youtube.com")
                } catch (_: Throwable) {
                    null
                }
                YouTubeSearchEngine.resolveDirectStreamUrl(appCtx, cleanId, ytCookies)
            } catch (_: Throwable) {}
        }
    }

    fun selectAndLoadVideo(
        context: Context,
        roomId: String,
        video: YouTubeVideoItem,
        autoPlay: Boolean = true,
        seekSec: Float = 0f,
        fromRemoteSync: Boolean = false,
        onStreamResolved: ((resolvedDirect: Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val cleanId = video.id.trim()
        if (cleanId.isEmpty()) return

        val sameVideoAlreadyLoaded = activeRoomId == roomId &&
            currentVideo.id.equals(cleanId, ignoreCase = false) &&
            !webViewCrashFallback &&
            (isResolvingStream || resolvedDirectStream != null || useWebViewFallback)

        if (sameVideoAlreadyLoaded) {
            if (video.title.isNotBlank() && currentVideo.title != video.title) {
                currentVideo = currentVideo.copy(title = video.title)
            }
            val applyChanges = {
                if (seekSec >= 0f && kotlin.math.abs(currentPositionSec - seekSec) >= 1.5f) {
                    seekTo(seekSec, fromRemoteSync = true)
                }
                if (autoPlay != isPlaying) {
                    setPlaybackPlaying(appCtx, autoPlay, fromSystemInterrupt = true, fromRemoteSync = true)
                }
            }
            if (fromRemoteSync) {
                applyRemoteState { applyChanges() }
            } else {
                applyChanges()
            }
            return
        }

        Log.d(TAG, "[YTSyncDebug] selectAndLoadVideo id=$cleanId autoPlay=$autoPlay seekSec=$seekSec fromRemote=$fromRemoteSync")
        isReleasedExplicitly = false
        resolveJob?.cancel()
        resolveJob = null
        val keepWarmWebView = useWebViewFallback && retainedWebView != null && retainedWebView?.tag != "wv_destroyed" && !webViewCrashFallback
        releaseExoPlayerOnly()
        if (!keepWarmWebView) {
            releaseRetainedWebViewOnly()
        }
        fallbackProxyAttemptedForId = ""

        currentVideo = video.copy(
            id = cleanId,
            thumbnailUrl = video.thumbnailUrl.ifBlank { "https://img.youtube.com/vi/$cleanId/hqdefault.jpg" }
        )
        resolvedDirectStream = null
        useWebViewFallback = false
        webViewCrashFallback = false
        isMediaPrepared = false
        hasMeasuredDuration = false
        totalDurationSec = 100f
        actualWebViewPlayerState = -1
        if (!keepWarmWebView) {
            isWebPlayerReady = false
        }
        isPlaying = autoPlay
        val nowLoadMs = System.currentTimeMillis()
        lastVideoLoadedAtMs = nowLoadMs
        lastPlayCommandAtMs = nowLoadMs
        if (seekSec > 0.5f) {
            lastSeekIssuedAtMs = nowLoadMs
        }
        if (!fromRemoteSync) {
            lastLocalControlAtMs = nowLoadMs
        }
        currentPositionSec = seekSec.coerceAtLeast(0f)
        pendingSeekSec = seekSec.coerceAtLeast(0f)
        lastPendingSeekRetryMs = if (seekSec > 0f) nowLoadMs else 0L
        pendingSeekRetryCount = 0
        isResolvingStream = true

        resolveJob = scope.launch {
            val ytCookies = try {
                CookieManager.getInstance().getCookie("https://www.youtube.com")
            } catch (_: Throwable) {
                null
            }
            val stream = withContext(Dispatchers.IO) {
                try {
                    YouTubeSearchEngine.resolveDirectStreamUrl(appCtx, cleanId, ytCookies)
                } catch (_: Throwable) {
                    null
                }
            }
            if (isReleasedExplicitly || activeRoomId != roomId || currentVideo.id != cleanId) {
                return@launch
            }
            // Refresh live master sync position & play state right after async resolution finishes
            if (!isHostForCurrentRoom) {
                val master = liveMasterStateProvider?.invoke()
                if (master != null && master.first) {
                    val liveTarget = master.second.coerceAtLeast(0f)
                    val masterWantPlay = master.third
                    isPlaying = masterWantPlay
                    currentPositionSec = liveTarget
                    pendingSeekSec = liveTarget
                }
            }
            isResolvingStream = false
            if (stream != null) {
                if (keepWarmWebView) {
                    releaseRetainedWebViewOnly()
                }
                resolvedDirectStream = stream
                useWebViewFallback = false
                prepareExoPlayer(appCtx, stream, cleanId)
                onStreamResolved?.invoke(true)
            } else {
                useWebViewFallback = true
                abandonMediaAudioFocus(appCtx)
                if (shareVideoAudioEnabled) {
                    setShareVideoAudio(false)
                }
                if (keepWarmWebView) {
                    val liveSeek = pendingSeekSec.coerceAtLeast(currentPositionSec).toInt().coerceAtLeast(0)
                    val remotePrefix = "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1400); } "
                    evaluateJsInRetainedWebView("${remotePrefix}if (typeof loadVideoById === 'function') { loadVideoById('${cleanId.replace("'", "")}', $isPlaying, $liveSeek); }")
                }
                if (isPlaying) {
                    YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, true)
                }
                onStreamResolved?.invoke(false)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun prepareExoPlayer(
        appCtx: Context,
        stream: YouTubeSearchEngine.ResolvedYouTubeStream,
        videoId: String
    ) {
        releaseExoPlayerOnly()
        try {
            val audioBufferSink = object : TeeAudioProcessor.AudioBufferSink {
                override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                    pcmSampleRate = if (sampleRateHz > 0) sampleRateHz else 44100
                    pcmChannelCount = if (channelCount in 1..2) channelCount else 2
                    pcmEncoding = encoding
                    pcmChunkPendingBuffer.reset()
                }

                override fun handleBuffer(buffer: ByteBuffer) {
                    if (!shareVideoAudioEnabled || !isHostForCurrentRoom || isReleasedExplicitly) return
                    val remaining = buffer.remaining()
                    if (remaining <= 0) return
                    // Copy bytes out quickly without blocking ExoPlayer's audio thread
                    val dup = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                    val raw = ByteArray(remaining)
                    dup.get(raw)
                    val sr = pcmSampleRate
                    val ch = pcmChannelCount
                    val enc = pcmEncoding
                    if (queuedPcmChunks.get() > 24) {
                        // Prevent backlog under slow CPU
                        return
                    }
                    queuedPcmChunks.incrementAndGet()
                    pcmExecutor.execute {
                        try {
                            dispatchPcmChunkToAgora(raw, sr, ch, enc)
                        } finally {
                            queuedPcmChunks.decrementAndGet()
                        }
                    }
                }
            }

            val teeProcessor = TeeAudioProcessor(audioBufferSink)
            val renderersFactory = object : DefaultRenderersFactory(appCtx) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioOutputPlaybackParameters: Boolean
                ): AudioSink {
                    return DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setAudioProcessors(arrayOf<AudioProcessor>(teeProcessor))
                        .build()
                }
            }

            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(stream.userAgent)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8000)
                .setReadTimeoutMs(10000)

            val mediaSourceFactory = if (stream.isHls) {
                HlsMediaSource.Factory(httpFactory)
            } else {
                DefaultMediaSourceFactory(httpFactory)
            }

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    5000,   // minBufferMs
                    20000,  // maxBufferMs
                    450,    // bufferForPlaybackMs (fast start)
                    900     // bufferForPlaybackAfterRebufferMs
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            val player = ExoPlayer.Builder(appCtx, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .build()

            val exoAudioAttrs = AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setUsage(C.USAGE_MEDIA)
                .build()
            player.setAudioAttributes(exoAudioAttrs, false)
            player.setWakeMode(C.WAKE_MODE_NETWORK)
            player.volume = getEffectiveLocalVolume()

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (exoPlayer !== player) return
                    when (playbackState) {
                        Player.STATE_READY -> {
                            isMediaPrepared = true
                            val durMs = player.duration
                            if (durMs > 0L && durMs != C.TIME_UNSET) {
                                totalDurationSec = durMs / 1000f
                                hasMeasuredDuration = true
                            }
                            if (pendingSeekSec > 0.5f) {
                                val actualPosSec = (player.currentPosition.coerceAtLeast(0L)) / 1000f
                                if (kotlin.math.abs(actualPosSec - pendingSeekSec) >= 2.2f) {
                                    val targetMs = (pendingSeekSec * 1000f).toLong()
                                    applyRemoteState(holdDurationMs = 1100L) {
                                        player.seekTo(targetMs)
                                    }
                                    lastSeekIssuedAtMs = System.currentTimeMillis()
                                    currentPositionSec = pendingSeekSec
                                } else {
                                    currentPositionSec = actualPosSec
                                }
                                pendingSeekSec = 0f
                            }
                            if (!isHostForCurrentRoom) {
                                val master = liveMasterStateProvider?.invoke()
                                if (master != null && master.first) {
                                    val expectedPos = master.second.coerceAtLeast(0f)
                                    val masterWantPlay = master.third
                                    val curPosSec = (player.currentPosition.coerceAtLeast(0L)) / 1000f
                                    val nowMs = System.currentTimeMillis()
                                    if (kotlin.math.abs(curPosSec - expectedPos) >= 4.5f && (nowMs - lastSeekIssuedAtMs >= 5500L)) {
                                        applyRemoteState(holdDurationMs = 1100L) {
                                            try {
                                                player.seekTo((expectedPos * 1000f).toLong())
                                                lastSeekIssuedAtMs = nowMs
                                                currentPositionSec = expectedPos
                                                pendingSeekSec = 0f
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                    if (isPlaying != masterWantPlay || player.playWhenReady != masterWantPlay || (masterWantPlay && !player.isPlaying)) {
                                        applyRemoteState(holdDurationMs = 1100L) {
                                            isPlaying = masterWantPlay
                                            lastPlayCommandAtMs = System.currentTimeMillis()
                                            try {
                                                player.playWhenReady = masterWantPlay
                                                if (masterWantPlay) {
                                                    requestMediaAudioFocus(appCtx)
                                                    player.play()
                                                } else {
                                                    player.pause()
                                                }
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                }
                            }
                            if (!isApplyingRemoteState) {
                                onPlayerReadyOrUnbuffered?.invoke()
                            }
                        }
                        Player.STATE_ENDED -> {
                            isPlaying = false
                            YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, false)
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                    if (exoPlayer !== player || !isMediaPrepared || isApplyingRemoteState) return
                    Log.d(TAG, "[YTSyncDebug] Exo onIsPlayingChanged=$isPlayingNow expected=$isPlaying isHost=$isHostForCurrentRoom")
                    if (!isHostForCurrentRoom && isPlayingNow != isPlaying) {
                        onPlayerReadyOrUnbuffered?.invoke()
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    lastVideoSizeWidth = videoSize.width
                    lastVideoSizeHeight = videoSize.height
                    mainHandler.post {
                        currentTextureView?.let { tv ->
                            applyTextureAspectRatio(tv, videoSize.width, videoSize.height)
                        }
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    if (exoPlayer !== player) return
                    val heights = sortedSetOf<Int>(compareByDescending { it })
                    for (group in tracks.groups) {
                        if (group.type == C.TRACK_TYPE_VIDEO && group.isSupported) {
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                if (fmt.height >= 144) heights.add(fmt.height)
                            }
                        }
                    }
                    availableVideoHeights = heights.toList()
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w(TAG, "ExoPlayer error for $videoId: ${error.errorCodeName} - ${error.message}")
                    if (exoPlayer !== player) return
                    val fallback = stream.fallbackProxyUrl
                    if (fallback.isNotBlank() && fallback != stream.url && fallbackProxyAttemptedForId != videoId) {
                        fallbackProxyAttemptedForId = videoId
                        val nextStream = stream.copy(url = fallback, fallbackProxyUrl = "")
                        resolvedDirectStream = nextStream
                        prepareExoPlayer(appCtx, nextStream, videoId)
                    } else {
                        YouTubeSearchEngine.invalidateCachedStream(videoId)
                        releaseExoPlayerOnly()
                        resolvedDirectStream = null
                        useWebViewFallback = true
                        abandonMediaAudioFocus(appCtx)
                        if (shareVideoAudioEnabled) {
                            setShareVideoAudio(false)
                        }
                    }
                }
            })

            currentTextureView?.let { tv ->
                if (tv.isAvailable && tv.surfaceTexture != null) {
                    bindSurfaceTexture(player, tv.surfaceTexture!!)
                }
            } ?: currentSurfaceTexture?.let { st ->
                bindSurfaceTexture(player, st)
            }

            val mediaItem = MediaItem.fromUri(stream.url)
            player.setMediaItem(mediaItem)
            if (pendingSeekSec > 1.2f) {
                player.seekTo((pendingSeekSec * 1000f).toLong())
            }
            player.playWhenReady = isPlaying
            if (isPlaying) {
                requestMediaAudioFocus(appCtx)
                YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, true)
            }
            player.prepare()
            exoPlayer = player
            startProgressLoop()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize ExoPlayer: ${t.message}", t)
            releaseExoPlayerOnly()
            val fallback = stream.fallbackProxyUrl
            if (fallback.isNotBlank() && fallback != stream.url && fallbackProxyAttemptedForId != videoId) {
                fallbackProxyAttemptedForId = videoId
                val nextStream = stream.copy(url = fallback, fallbackProxyUrl = "")
                resolvedDirectStream = nextStream
                prepareExoPlayer(appCtx, nextStream, videoId)
            } else {
                resolvedDirectStream = null
                useWebViewFallback = true
                abandonMediaAudioFocus(appCtx)
                if (shareVideoAudioEnabled) {
                    setShareVideoAudio(false)
                }
            }
        }
    }

    private fun dispatchPcmChunkToAgora(
        rawBytes: ByteArray,
        sampleRate: Int,
        channels: Int,
        encoding: Int
    ) {
        if (!shareVideoAudioEnabled || !isHostForCurrentRoom) return
        val pcm16Bytes = if (encoding == C.ENCODING_PCM_FLOAT) {
            val samples = rawBytes.size / 4
            val out = ByteArray(samples * 2)
            val inBuf = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until samples) {
                val f = inBuf.getFloat().coerceIn(-1.0f, 1.0f)
                outBuf.putShort((f * 32767f).toInt().toShort())
            }
            out
        } else {
            rawBytes
        }

        // Push exact 10ms PCM frames for cleanest Agora mixing
        val safeRate = if (sampleRate > 0) sampleRate else 44100
        val safeCh = if (channels in 1..2) channels else 2
        val frame10MsBytes = (safeRate / 100) * safeCh * 2
        if (frame10MsBytes <= 0) return

        synchronized(pcmChunkPendingBuffer) {
            pcmChunkPendingBuffer.write(pcm16Bytes, 0, pcm16Bytes.size)
            val accumulated = pcmChunkPendingBuffer.toByteArray()
            if (accumulated.size < frame10MsBytes) return
            var offset = 0
            while (offset + frame10MsBytes <= accumulated.size) {
                val frame = accumulated.copyOfRange(offset, offset + frame10MsBytes)
                ZegoCallManager.pushWatchPartyVideoAudioFrame(frame, safeRate, safeCh)
                offset += frame10MsBytes
            }
            pcmChunkPendingBuffer.reset()
            if (offset < accumulated.size) {
                pcmChunkPendingBuffer.write(accumulated, offset, accumulated.size - offset)
            }
        }
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && exoPlayer != null && !isReleasedExplicitly) {
                val player = exoPlayer ?: break
                try {
                    val durMs = player.duration
                    val posMs = player.currentPosition
                    if (durMs > 0L && durMs != C.TIME_UNSET) {
                        totalDurationSec = durMs / 1000f
                        hasMeasuredDuration = true
                    }
                    if (posMs >= 0L) {
                        val posSec = posMs / 1000f
                        if (pendingSeekSec > 0.5f && kotlin.math.abs(posSec - pendingSeekSec) > 4.5f && isMediaPrepared && player.playbackState == Player.STATE_READY) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastPendingSeekRetryMs >= 3200L) {
                                if (pendingSeekRetryCount < 1) {
                                    pendingSeekRetryCount++
                                    lastPendingSeekRetryMs = nowMs
                                    lastSeekIssuedAtMs = nowMs
                                    player.seekTo((pendingSeekSec * 1000f).toLong())
                                } else {
                                    pendingSeekSec = 0f
                                    pendingSeekRetryCount = 0
                                    currentPositionSec = if (totalDurationSec > 0f) {
                                        posSec.coerceIn(0f, totalDurationSec)
                                    } else {
                                        posSec.coerceAtLeast(0f)
                                    }
                                }
                            }
                        } else {
                            if (pendingSeekSec > 0f && kotlin.math.abs(posSec - pendingSeekSec) <= 4.5f) {
                                pendingSeekSec = 0f
                                pendingSeekRetryCount = 0
                            }
                            currentPositionSec = if (totalDurationSec > 0f) {
                                posSec.coerceIn(0f, totalDurationSec)
                            } else {
                                posSec.coerceAtLeast(0f)
                            }
                        }
                    }
                } catch (_: Throwable) {}
                delay(350)
            }
        }
    }

    private fun bindSurfaceTexture(player: ExoPlayer?, st: SurfaceTexture) {
        if (player == null) return
        try {
            val existingSurface = currentVideoSurface
            if (currentSurfaceTexture === st && existingSurface != null && existingSurface.isValid) {
                if (surfaceBoundPlayer !== player) {
                    player.setVideoSurface(existingSurface)
                    surfaceBoundPlayer = player
                }
                return
            }
            currentSurfaceTexture = st
            try { currentVideoSurface?.release() } catch (_: Throwable) {}
            val newSurface = Surface(st)
            currentVideoSurface = newSurface
            player.setVideoSurface(newSurface)
            surfaceBoundPlayer = player
        } catch (t: Throwable) {
            Log.w(TAG, "bindSurfaceTexture warning: ${t.message}")
        }
    }

    @Volatile private var lastTransformViewHash: Int = 0
    @Volatile private var lastTransformViewW: Int = 0
    @Volatile private var lastTransformViewH: Int = 0
    @Volatile private var lastTransformVideoW: Int = 0
    @Volatile private var lastTransformVideoH: Int = 0
    @Volatile private var lastTransformFillMode: Boolean = false

    fun setFullscreenFill(enabled: Boolean) {
        val changed = fullscreenFillMode != enabled
        fullscreenFillMode = enabled
        if (!changed) return
        currentTextureView?.let { tv ->
            val applyNow = {
                if (lastVideoSizeWidth > 0 && lastVideoSizeHeight > 0) {
                    applyTextureAspectRatio(tv, lastVideoSizeWidth, lastVideoSizeHeight)
                } else {
                    lastTransformViewHash = 0
                    tv.setTransform(Matrix())
                }
            }
            applyNow()
            tv.post { applyNow() }
        }
    }

    fun applyTextureAspectRatio(tv: TextureView, videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val viewWidth = tv.width.toFloat()
        val viewHeight = tv.height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f) {
            tv.post { applyTextureAspectRatio(tv, videoWidth, videoHeight) }
            return
        }
        val tvHash = System.identityHashCode(tv)
        val vwInt = tv.width
        val vhInt = tv.height
        if (tvHash == lastTransformViewHash &&
            vwInt == lastTransformViewW &&
            vhInt == lastTransformViewH &&
            videoWidth == lastTransformVideoW &&
            videoHeight == lastTransformVideoH &&
            fullscreenFillMode == lastTransformFillMode
        ) {
            return
        }
        lastTransformViewHash = tvHash
        lastTransformViewW = vwInt
        lastTransformViewH = vhInt
        lastTransformVideoW = videoWidth
        lastTransformVideoH = videoHeight
        lastTransformFillMode = fullscreenFillMode

        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewWidth / viewHeight
        val scaleX: Float
        val scaleY: Float
        if (fullscreenFillMode) {
            // Full-bleed centerCrop scaling so there are zero side/top/bottom black margins
            if (videoAspect > viewAspect) {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            } else {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            }
        } else {
            // Exact original aspect fit
            if (videoAspect > viewAspect) {
                scaleX = 1f
                scaleY = viewAspect / videoAspect
            } else {
                scaleX = videoAspect / viewAspect
                scaleY = 1f
            }
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        tv.setTransform(matrix)
    }

    fun attachTextureView(textureView: TextureView) {
        val sameView = currentTextureView === textureView
        currentTextureView = textureView
        if (textureView.isAvailable) {
            textureView.surfaceTexture?.let { st ->
                val alreadyBound = sameView &&
                    currentSurfaceTexture === st &&
                    surfaceBoundPlayer === exoPlayer &&
                    currentVideoSurface?.isValid == true
                if (!alreadyBound) {
                    bindSurfaceTexture(exoPlayer, st)
                }
            }
        }
        if (lastVideoSizeWidth > 0 && lastVideoSizeHeight > 0) {
            applyTextureAspectRatio(textureView, lastVideoSizeWidth, lastVideoSizeHeight)
        }
    }

    fun onSurfaceTextureAvailable(textureView: TextureView, st: SurfaceTexture) {
        currentTextureView = textureView
        bindSurfaceTexture(exoPlayer, st)
        if (lastVideoSizeWidth > 0 && lastVideoSizeHeight > 0) {
            applyTextureAspectRatio(textureView, lastVideoSizeWidth, lastVideoSizeHeight)
        }
    }

    fun onSurfaceTextureSizeChanged(textureView: TextureView) {
        if (lastVideoSizeWidth > 0 && lastVideoSizeHeight > 0) {
            applyTextureAspectRatio(textureView, lastVideoSizeWidth, lastVideoSizeHeight)
        }
    }

    @Volatile private var fullscreenTransitionUntilMs: Long = 0L

    fun markFullscreenTransition(windowMs: Long = 1800L) {
        fullscreenTransitionUntilMs = System.currentTimeMillis() + windowMs
    }

    fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val inTransition = System.currentTimeMillis() < fullscreenTransitionUntilMs
        if (currentSurfaceTexture === st) {
            if (!inTransition) {
                try { exoPlayer?.clearVideoSurface(currentVideoSurface) } catch (_: Throwable) {}
            }
            try { currentVideoSurface?.release() } catch (_: Throwable) {}
            currentVideoSurface = null
            currentSurfaceTexture = null
            if (inTransition) {
                surfaceBoundPlayer = null
            }
        }
        return true
    }

    fun detachTextureView(textureView: TextureView) {
        val inTransition = System.currentTimeMillis() < fullscreenTransitionUntilMs
        val st = try { textureView.surfaceTexture } catch (_: Throwable) { null }
        if (currentTextureView === textureView) {
            currentTextureView = null
        }
        if (st != null && currentSurfaceTexture === st) {
            if (!inTransition) {
                try { exoPlayer?.clearVideoSurface(currentVideoSurface) } catch (_: Throwable) {}
            }
            try { currentVideoSurface?.release() } catch (_: Throwable) {}
            currentVideoSurface = null
            currentSurfaceTexture = null
            if (inTransition) {
                surfaceBoundPlayer = null
            }
        }
    }

    fun grabCurrentBitmapPreview(): Bitmap? {
        return try {
            val tv = currentTextureView ?: return null
            if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) return null
            tv.getBitmap(160, 90)
        } catch (_: Throwable) {
            null
        }
    }

    fun previewThumbUrlForSeek(targetSec: Float, durationSec: Float): String {
        val vid = currentVideo.id.trim().replace(Regex("[^a-zA-Z0-9_-]"), "").take(16)
        if (vid.isBlank()) return currentVideo.thumbnailUrl
        val ratio = if (durationSec > 1f) (targetSec / durationSec).coerceIn(0f, 1f) else 0f
        return when {
            ratio < 0.12f -> "https://i.ytimg.com/vi/$vid/mqdefault.jpg"
            ratio < 0.42f -> "https://i.ytimg.com/vi/$vid/hq1.jpg"
            ratio < 0.74f -> "https://i.ytimg.com/vi/$vid/hq2.jpg"
            else -> "https://i.ytimg.com/vi/$vid/hq3.jpg"
        }
    }

    suspend fun grabPreviewFrameAtSec(targetSec: Float): Bitmap? {
        val stream = resolvedDirectStream
        if (stream != null && !stream.isHls && stream.url.isNotBlank()) {
            val directFrame = SeekPreviewFrameEngine.getFrameFromDirectStream(
                rawUrl = stream.url,
                userAgent = stream.userAgent,
                targetSec = targetSec
            )
            if (directFrame != null && !directFrame.isRecycled) return directFrame
        }
        val vid = currentVideo.id.trim()
        if (vid.isNotBlank()) {
            val spriteTile = SeekPreviewFrameEngine.getYouTubeStoryboardTile(
                videoId = vid,
                targetSec = targetSec,
                durationSec = totalDurationSec
            )
            if (spriteTile != null && !spriteTile.isRecycled) return spriteTile
        }
        return null
    }

    fun getOrCreateRetainedWebView(
        context: Context,
        configureAndLoad: (BackgroundKeepAliveWebView) -> Unit
    ): BackgroundKeepAliveWebView {
        val existing = retainedWebView
        if (existing != null && existing.tag != "wv_destroyed") {
            (existing.context as? MutableContextWrapper)?.baseContext = context
            (existing.parent as? ViewGroup)?.removeView(existing)
            try {
                existing.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                existing.setBackgroundColor(AndroidColor.TRANSPARENT)
                existing.onResume()
                existing.resumeTimers()
            } catch (_: Throwable) {}
            return existing
        }
        val wrappedContext = MutableContextWrapper(context)
        val created = BackgroundKeepAliveWebView(wrappedContext).apply {
            keepAliveInBackground = true
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(AndroidColor.TRANSPARENT)
            isFocusable = true
            isFocusableInTouchMode = true
            onResume()
            resumeTimers()
            configureAndLoad(this)
        }
        retainedWebView = created
        return created
    }

    fun detachRetainedWebView(webView: WebView?, expectedParent: ViewGroup? = null) {
        if (webView == null) return
        try {
            val currentParent = webView.parent as? ViewGroup
            if (expectedParent != null && currentParent !== expectedParent) {
                return
            }
            currentParent?.removeView(webView)
            (webView.context as? MutableContextWrapper)?.baseContext = appContextRef ?: webView.context.applicationContext
        } catch (_: Throwable) {}
    }

    fun evaluateJsInRetainedWebView(js: String) {
        if (isReleasedExplicitly) return
        try {
            val wv = retainedWebView ?: return
            if (wv.tag != "wv_destroyed") {
                wv.evaluateJavascript(js, null)
            }
        } catch (_: Throwable) {}
    }

    fun onWebViewPlayerReady() {
        isWebPlayerReady = true
        if (appContextRef == null) return
        val master = if (!isHostForCurrentRoom) liveMasterStateProvider?.invoke() else null
        val targetPlay = if (master != null && master.first) master.third else isPlaying
        val targetSeek = if (master != null && master.first) master.second.coerceAtLeast(0f) else pendingSeekSec.takeIf { it > 0.5f }
        val nowMs = System.currentTimeMillis()
        applyRemoteState(holdDurationMs = 1200L) {
            isPlaying = targetPlay
            lastPlayCommandAtMs = nowMs
            // Use AND (not OR): only seek if player position actually differs from targetSeek by >= 2.5s
            if (targetSeek != null &&
                kotlin.math.abs(currentPositionSec - targetSeek) >= 2.5f &&
                !isBufferingNow() &&
                (nowMs - lastSeekIssuedAtMs >= 3500L)
            ) {
                lastSeekIssuedAtMs = nowMs
                currentPositionSec = targetSeek
                pendingSeekSec = targetSeek
                evaluateJsInRetainedWebView(
                    "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1400); } " +
                        "if (typeof seekTo === 'function') { seekTo($targetSeek); }"
                )
            }
            val cmd = if (targetPlay) "playVideo()" else "pauseVideo()"
            evaluateJsInRetainedWebView(
                "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1200); } " +
                    "if (typeof ${if (targetPlay) "playVideo" else "pauseVideo"} === 'function') { $cmd; }"
            )
        }
    }

    fun updateWebViewActualState(state: Int) {
        actualWebViewPlayerState = state
        lastWebViewStateReportedAtMs = System.currentTimeMillis()
        if (state == 1 || state == 2 || state == 3 || state == 5) {
            isWebPlayerReady = true
        }
    }

    fun updateWebViewReportedTime(currSec: Float, durSec: Float, playerState: Int = -99) {
        if (playerState != -99) {
            updateWebViewActualState(playerState)
        }
        if (durSec > 0f) {
            totalDurationSec = durSec
            hasMeasuredDuration = true
        }
        if (pendingSeekSec > 0.5f && kotlin.math.abs(currSec - pendingSeekSec) > 4.5f) {
            // While player hasn't even started playing at 0s yet, or is buffering, wait calmly without wiping pendingSeekSec
            if (durSec <= 1f || currSec < 0.35f || actualWebViewPlayerState == 3) {
                return
            }
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastPendingSeekRetryMs >= 3400L) {
                if (pendingSeekRetryCount < 1) {
                    pendingSeekRetryCount++
                    lastPendingSeekRetryMs = nowMs
                    lastSeekIssuedAtMs = nowMs
                    evaluateJsInRetainedWebView(
                        "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1300); } " +
                            "if (typeof seekTo === 'function') { seekTo($pendingSeekSec); }"
                    )
                } else {
                    pendingSeekSec = 0f
                    pendingSeekRetryCount = 0
                    currentPositionSec = currSec.coerceAtLeast(0f)
                }
            }
        } else {
            if (pendingSeekSec > 0f && kotlin.math.abs(currSec - pendingSeekSec) <= 4.5f) {
                pendingSeekSec = 0f
                pendingSeekRetryCount = 0
            }
            currentPositionSec = currSec.coerceAtLeast(0f)
        }
    }

    fun isUnderlyingPlayerActuallyPlaying(): Boolean {
        val player = exoPlayer
        if (!useWebViewFallback && player != null) {
            return try {
                player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
            } catch (_: Throwable) {
                false
            }
        }
        if (useWebViewFallback) {
            return actualWebViewPlayerState == 1 || actualWebViewPlayerState == 3
        }
        return false
    }

    fun forceReapplyPlaybackToUnderlyingPlayer(
        context: Context,
        play: Boolean,
        seekSec: Float? = null
    ) {
        val nowMs = System.currentTimeMillis()
        if (seekSec != null && !isBufferingNow() && (nowMs - lastSeekIssuedAtMs >= 5500L)) {
            seekTo(seekSec, fromRemoteSync = true, fromDriftCorrection = true)
        }
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        applyRemoteState(holdDurationMs = 1200L) {
            isPlaying = play
            lastPlayCommandAtMs = System.currentTimeMillis()
            val useNativeExo = !useWebViewFallback && exoPlayer != null
            if (play) {
                if (useNativeExo) {
                    requestMediaAudioFocus(appCtx)
                } else if (hasHeldNativeAudioFocus || audioFocusRequest != null) {
                    abandonMediaAudioFocus(appCtx)
                }
                if (currentVideo.id.isNotBlank()) {
                    YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, true)
                }
            } else {
                if (currentVideo.id.isNotBlank()) {
                    YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, false)
                }
            }
            val player = exoPlayer
            if (player != null && !useWebViewFallback) {
                try {
                    player.playWhenReady = play
                    if (play) player.play() else player.pause()
                } catch (_: Throwable) {}
            } else if (useWebViewFallback) {
                val fn = if (play) "playVideo" else "pauseVideo"
                evaluateJsInRetainedWebView(
                    "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1100); } " +
                        "if (typeof $fn === 'function') { $fn(); }"
                )
            }
        }
    }

    fun setPlaybackPlaying(
        context: Context,
        play: Boolean,
        fromSystemInterrupt: Boolean = false,
        fromRemoteSync: Boolean = false
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val nowCmdMs = System.currentTimeMillis()
        lastPlayCommandAtMs = nowCmdMs
        if (!fromSystemInterrupt && !fromRemoteSync) {
            wasPlayingBeforeVoipCall = false
            lastLocalControlAtMs = nowCmdMs
        }
        val executeChange = {
            isPlaying = play
            val useNativeExo = !useWebViewFallback && exoPlayer != null
            if (play) {
                if (useNativeExo) {
                    requestMediaAudioFocus(appCtx)
                } else if (hasHeldNativeAudioFocus || audioFocusRequest != null) {
                    // Chromium WebView manages its own HTML5 media audio focus; only release if native Exo held it
                    abandonMediaAudioFocus(appCtx)
                }
                if (currentVideo.id.isNotBlank()) {
                    YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, true)
                }
            } else {
                if (currentVideo.id.isNotBlank()) {
                    YouTubePlaybackService.startOrUpdate(appCtx, currentVideo.title, false)
                }
            }
            val player = exoPlayer
            if (player != null && !useWebViewFallback) {
                try {
                    player.playWhenReady = play
                    if (play) player.play() else player.pause()
                } catch (_: Throwable) {}
            }
            if (useWebViewFallback) {
                val remotePrefix = if (fromRemoteSync || fromSystemInterrupt) {
                    "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1200); } "
                } else ""
                if (play) {
                    evaluateJsInRetainedWebView("${remotePrefix}if (typeof playVideo === 'function') { playVideo(); }")
                } else {
                    evaluateJsInRetainedWebView("${remotePrefix}if (typeof pauseVideo === 'function') { pauseVideo(); }")
                }
            }
        }
        if (fromRemoteSync || fromSystemInterrupt) {
            applyRemoteState { executeChange() }
        } else {
            executeChange()
        }
    }

    fun seekTo(targetSec: Float, fromRemoteSync: Boolean = false, fromDriftCorrection: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        if (!fromRemoteSync) {
            lastLocalControlAtMs = nowMs
        }
        val safeSec = if (hasMeasuredDuration && totalDurationSec > 1f) {
            targetSec.coerceIn(0f, totalDurationSec)
        } else {
            targetSec.coerceAtLeast(0f)
        }
        if (fromDriftCorrection) {
            if (isBufferingNow()) return
            if (nowMs - lastSeekIssuedAtMs < 5500L) return
            if (kotlin.math.abs(currentPositionSec - safeSec) < 4.5f) return
        }
        if (kotlin.math.abs(currentPositionSec - safeSec) < 0.6f && pendingSeekSec <= 0.5f && (isMediaPrepared || useWebViewFallback)) {
            return
        }
        val executeSeek = {
            lastSeekIssuedAtMs = System.currentTimeMillis()
            currentPositionSec = safeSec
            pendingSeekSec = safeSec
            pendingSeekRetryCount = 0
            lastPendingSeekRetryMs = System.currentTimeMillis()
            val player = exoPlayer
            if (player != null && !useWebViewFallback) {
                if (isMediaPrepared) {
                    try {
                        player.seekTo((safeSec * 1000f).toLong())
                        pendingSeekSec = 0f
                    } catch (_: Throwable) {}
                }
            } else if (useWebViewFallback) {
                val remotePrefix = if (fromRemoteSync) {
                    "if (typeof window.__setRemoteApplying === 'function') { window.__setRemoteApplying(1400); } "
                } else ""
                evaluateJsInRetainedWebView("${remotePrefix}if (typeof seekTo === 'function') { seekTo($safeSec); }")
            }
        }
        if (fromRemoteSync) {
            applyRemoteState(holdDurationMs = 1200L) { executeSeek() }
        } else {
            executeSeek()
        }
    }

    private fun releaseExoPlayerOnly() {
        progressJob?.cancel()
        progressJob = null
        isMediaPrepared = false
        surfaceBoundPlayer = null
        val old = exoPlayer
        exoPlayer = null
        if (old != null) {
            try { old.clearVideoSurface() } catch (_: Throwable) {}
            try { old.stop() } catch (_: Throwable) {}
            try { old.release() } catch (_: Throwable) {}
        }
    }

    private fun releaseRetainedWebViewOnly() {
        val wv = retainedWebView
        retainedWebView = null
        if (wv != null) {
            try {
                wv.keepAliveInBackground = false
                if (wv.tag != "wv_destroyed") {
                    wv.tag = "wv_destroyed"
                    wv.stopLoading()
                    wv.onPause()
                    wv.loadUrl("about:blank")
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.destroy()
                }
            } catch (_: Throwable) {}
        }
    }

    fun releaseRoom(context: Context, roomId: String? = null) {
        if (roomId != null && activeRoomId.isNotBlank() && activeRoomId != roomId) {
            return
        }
        val appCtx = context.applicationContext ?: context
        isReleasedExplicitly = true
        resolveJob?.cancel()
        resolveJob = null
        shareVideoAudioEnabled = false
        isRemoteVideoAudioShared = false
        wasPlayingBeforeVoipCall = false
        ZegoCallManager.setWatchPartyVideoAudioBroadcast(false)
        releaseExoPlayerOnly()
        releaseRetainedWebViewOnly()
        abandonMediaAudioFocus(appCtx)
        YouTubePlaybackService.stop(appCtx)
        try { currentVideoSurface?.release() } catch (_: Throwable) {}
        currentVideoSurface = null
        currentSurfaceTexture = null
        currentTextureView = null
        activeRoomId = ""
        activeRoomTitle = ""
        resolvedDirectStream = null
        useWebViewFallback = false
        isResolvingStream = false
        currentVideo = YouTubeVideoItem(
            id = "",
            title = "بانتظار اختيار فيديو",
            channelTitle = "الغرفة فارغة",
            duration = "",
            viewCount = "",
            publishedTime = "",
            thumbnailUrl = ""
        )
        isPlaying = false
        currentPositionSec = 0f
        totalDurationSec = 100f
        hasMeasuredDuration = false
        pendingSeekSec = 0f
        lastPendingSeekRetryMs = 0L
        pendingSeekRetryCount = 0
        lastLocalControlAtMs = 0L
        actualWebViewPlayerState = -1
        isWebPlayerReady = false
        lastWebViewStateReportedAtMs = 0L
        lastSeekIssuedAtMs = 0L
        lastPlayCommandAtMs = 0L
        lastVideoLoadedAtMs = 0L
        isApplyingRemoteState = false
        onPlayerReadyOrUnbuffered = null
        liveMasterStateProvider = null
    }
}
