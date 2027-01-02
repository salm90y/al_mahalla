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
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.VlessWsProxyEngine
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
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class MediaStreamRoomKind {
    MOVIES,
    TV,
    M3U
}

/**
 * Retained Watch-Party Direct Stream Playback Controller for Movies, TV Channels, and M3U Watch Rooms.
 * Survives background/foreground transitions, rotation, sub-tab switches, and recompositions
 * without tearing down ExoPlayer / retained WebView until explicit room exit.
 */
object MediaStreamPlaybackHolder {
    private const val TAG = "MediaStreamPlayback"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val pcmExecutor = Executors.newSingleThreadExecutor()
    private val queuedPcmChunks = AtomicInteger(0)

    var activeRoomId by mutableStateOf("")
        private set
    var activeRoomTitle by mutableStateOf("")
        private set
    var activeKind by mutableStateOf(MediaStreamRoomKind.MOVIES)
        private set

    var currentStreamUrl by mutableStateOf("")
        private set
    var currentEffectiveUrl by mutableStateOf("")
        private set
    var currentMediaTitle by mutableStateOf("بانتظار اختيار البث")
        private set
    var currentPosterUrl by mutableStateOf("")
        private set
    var isLiveStream by mutableStateOf(false)
        private set
    var useCloudProxy by mutableStateOf(false)
        private set

    var useWebViewFallback by mutableStateOf(false)
        private set
    var webViewCrashFallback by mutableStateOf(false)
    @Volatile
    private var vlessFallbackAttemptedForUrl: String = ""
    @Volatile
    private var pendingRequiredVlessNodeId: String = ""
    var isMediaPrepared by mutableStateOf(false)
        private set
    var isResolvingStream by mutableStateOf(false)
        private set
    var playbackErrorText by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(true)
        private set
    var userVolume by mutableFloatStateOf(1.0f)
        private set
    var currentPositionSec by mutableFloatStateOf(0f)
        private set
    var totalDurationSec by mutableFloatStateOf(100f)
        private set
    var pendingSeekSec by mutableFloatStateOf(0f)
    var lastVideoSizeWidth by mutableIntStateOf(0)
        private set
    var lastVideoSizeHeight by mutableIntStateOf(0)
        private set
    var playbackClockRevision by mutableIntStateOf(0)
        private set
    var playbackSpeed by mutableFloatStateOf(1.0f)
        private set
    var fullscreenFillMode by mutableStateOf(false)
        private set
    var availableVideoHeights by mutableStateOf<List<Int>>(emptyList())
        private set
    var selectedQualityHeight by mutableIntStateOf(0)
        private set

    fun selectVideoQuality(heightPx: Int) {
        val safeH = heightPx.coerceAtLeast(0)
        selectedQualityHeight = safeH
        try {
            val player = exoPlayer ?: return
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
        } catch (t: Throwable) {
            Log.w(TAG, "selectVideoQuality warning: ${t.message}")
        }
    }

    private fun bumpPlaybackClock() {
        playbackClockRevision = playbackClockRevision + 1
    }

    // Video-audio broadcast state
    var shareVideoAudioEnabled by mutableStateOf(false)
        private set
    var isRemoteVideoAudioShared by mutableStateOf(false)
        private set
    var isHostForCurrentRoom by mutableStateOf(false)
        private set

    private var exoPlayer: ExoPlayer? = null
    private var retainedWebView: BackgroundKeepAliveWebView? = null
    private var currentTextureView: TextureView? = null
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var currentVideoSurface: Surface? = null
    private var surfaceBoundPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var audioFocusRequest: Any? = null
    private var appContextRef: Context? = null
    private var wasPlayingBeforeVoipCall = false
    private val pcmChunkPendingBuffer = ByteArrayOutputStream(8192)
    @Volatile private var pcmSampleRate = 44100
    @Volatile private var pcmChannelCount = 2
    @Volatile private var pcmEncoding = C.ENCODING_PCM_16BIT
    @Volatile private var proxyFallbackAttemptedForUrl = ""
    @Volatile private var altFactoryAttemptedForUrl = ""
    @Volatile private var webViewFallbackAttemptedForUrl = ""
    @Volatile private var isReleasedExplicitly = false

    private val voipHookInstalled = AtomicBoolean(false)
    private val voipListener: (Boolean) -> Unit = { callActive ->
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

    private fun installVoipCallHookIfNeeded() {
        if (voipHookInstalled.compareAndSet(false, true)) {
            RealVoipEngine.addVoipCallSessionListener(voipListener)
        }
    }

    fun isHoldingRoom(roomId: String, kind: MediaStreamRoomKind): Boolean {
        return activeRoomId == roomId && activeKind == kind && !isReleasedExplicitly
    }

    fun ensureRoomSession(
        context: Context,
        roomId: String,
        roomTitle: String,
        kind: MediaStreamRoomKind,
        isHost: Boolean
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        installVoipCallHookIfNeeded()
        if (activeRoomId.isNotBlank() && (activeRoomId != roomId || activeKind != kind)) {
            releaseRoom(appCtx, activeRoomId)
        }
        isReleasedExplicitly = false
        activeRoomId = roomId
        activeKind = kind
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

    fun applyShareVideoAudio(enabled: Boolean): Boolean {
        if (enabled && (useWebViewFallback || currentStreamUrl.isBlank())) {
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
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "requestMediaAudioFocus warning: ${e.message}")
        }
    }

    private fun abandonMediaAudioFocus(context: Context) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {}
    }

    fun applyCloudProxyMode(context: Context, enabled: Boolean) {
        if (useCloudProxy == enabled) return
        useCloudProxy = enabled
        val url = currentStreamUrl
        if (url.isNotBlank() && activeRoomId.isNotBlank()) {
            selectAndLoadStream(
                context = context,
                roomId = activeRoomId,
                streamUrl = url,
                title = currentMediaTitle,
                posterUrl = currentPosterUrl,
                autoPlay = isPlaying,
                seekSec = if (isLiveStream) 0f else currentPositionSec,
                liveHint = isLiveStream,
                forceProxy = enabled,
                forceReload = true
            )
        }
    }

    private fun buildProxyUrl(context: Context, rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val base = CloudflareClient.getBaseUrl(context).trimEnd('/')
        if (trimmed.startsWith(base, ignoreCase = true) && trimmed.contains("/stream/proxy")) {
            return trimmed
        }
        val enc = try { URLEncoder.encode(trimmed, "UTF-8") } catch (_: Exception) { trimmed }
        return if (activeKind == MediaStreamRoomKind.MOVIES) {
            "$base/api/movies/stream?url=$enc"
        } else {
            "$base/api/tv/stream/proxy?url=$enc"
        }
    }

    private fun resolveUserAgentForStream(url: String): String {
        val lower = url.lowercase()
        val isIptvHost = lower.contains(":2052") ||
            lower.contains(":8080") ||
            lower.contains("get.php") ||
            lower.contains("output=mpegts") ||
            lower.endsWith(".ts") ||
            lower.contains(".ts?") ||
            lower.startsWith("http://")
        return if (isIptvHost) {
            "IPTVSmartersPro/1.0.0 (Linux; Android 14)"
        } else {
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
        }
    }

    private fun looksLikeHlsStream(url: String): Boolean {
        val lower = url.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        return pathOnly.endsWith(".m3u8") ||
            lower.contains("m3u8") ||
            lower.contains("output=hls")
    }

    private fun looksLikeDirectPlayableVideo(url: String): Boolean {
        val lower = url.trim().lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        return pathOnly.endsWith(".mp4") ||
            pathOnly.endsWith(".mkv") ||
            pathOnly.endsWith(".webm") ||
            pathOnly.endsWith(".m3u8") ||
            pathOnly.endsWith(".ts") ||
            pathOnly.endsWith(".flv") ||
            pathOnly.endsWith(".aac") ||
            pathOnly.endsWith(".mp3") ||
            lower.contains("output=hls") ||
            lower.contains("output=mpegts") ||
            lower.contains("/stream/proxy") ||
            lower.contains("/api/movies/stream") ||
            (lower.contains("/live/") && !lower.contains("get.php"))
    }

    fun selectAndLoadStream(
        context: Context,
        roomId: String,
        streamUrl: String,
        title: String,
        posterUrl: String = "",
        autoPlay: Boolean = true,
        seekSec: Float = 0f,
        liveHint: Boolean? = null,
        forceProxy: Boolean = useCloudProxy,
        forceReload: Boolean = false,
        referer: String = "",
        origin: String = "",
        userAgent: String = "",
        localCookie: String = "",
        requiredVlessNodeId: String = ""
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val cleanUrl = streamUrl.trim()
        if (cleanUrl.isEmpty()) return
        if (referer.isNotBlank() || origin.isNotBlank() || userAgent.isNotBlank() || localCookie.isNotBlank() || requiredVlessNodeId.isNotBlank()) {
            VlessWsProxyEngine.setStreamHeaders(
                cleanUrl,
                VlessWsProxyEngine.StreamRequestHeaders(
                    referer = referer,
                    origin = origin,
                    userAgent = userAgent,
                    cookie = localCookie,
                    vlessNodeId = requiredVlessNodeId
                )
            )
        }
        if (requiredVlessNodeId.isNotBlank()) {
            pendingRequiredVlessNodeId = requiredVlessNodeId
        }

        val sameStreamAlreadyLoaded = !forceReload &&
            activeRoomId == roomId &&
            currentStreamUrl == cleanUrl &&
            useCloudProxy == forceProxy &&
            (isMediaPrepared || isResolvingStream || useWebViewFallback)

        if (sameStreamAlreadyLoaded) {
            if (title.isNotBlank() && currentMediaTitle != title) {
                currentMediaTitle = title
            }
            if (posterUrl.isNotBlank() && currentPosterUrl != posterUrl) {
                currentPosterUrl = posterUrl
            }
            if (!isLiveStream && seekSec > 0f) {
                seekTo(seekSec)
            }
            if (autoPlay != isPlaying) {
                setPlaybackPlaying(appCtx, autoPlay)
            }
            return
        }

        isReleasedExplicitly = false
        releaseExoPlayerOnly()
        releaseRetainedWebViewOnly()
        proxyFallbackAttemptedForUrl = ""
        altFactoryAttemptedForUrl = ""
        webViewFallbackAttemptedForUrl = ""
        vlessFallbackAttemptedForUrl = ""
        playbackErrorText = null
        webViewCrashFallback = false
        useWebViewFallback = false

        currentStreamUrl = cleanUrl
        currentMediaTitle = title.ifBlank { "بث مباشر" }
        currentPosterUrl = posterUrl
        useCloudProxy = forceProxy
        val inferredLive = liveHint ?: (
            activeKind == MediaStreamRoomKind.TV ||
                cleanUrl.contains(".m3u8", ignoreCase = true) ||
                cleanUrl.contains(".ts", ignoreCase = true) ||
                cleanUrl.contains("/live/", ignoreCase = true)
            )
        isLiveStream = inferredLive
        isMediaPrepared = false
        isResolvingStream = true
        isPlaying = autoPlay
        currentPositionSec = if (inferredLive) 0f else seekSec.coerceAtLeast(0f)
        pendingSeekSec = if (inferredLive) 0f else seekSec.coerceAtLeast(0f)

        val isPlaylistFeed = cleanUrl.contains("get.php", ignoreCase = true) ||
            (cleanUrl.lowercase().substringBefore('?').endsWith(".m3u"))
        if (isPlaylistFeed && !looksLikeDirectPlayableVideo(cleanUrl)) {
            isResolvingStream = false
            playbackErrorText = "اختر فيلم أو قناة من القائمة بالأسفل لبدء البث"
            return
        }

        val targetUrl = if (forceProxy || cleanUrl.startsWith("http://", ignoreCase = true) && activeKind == MediaStreamRoomKind.TV && useCloudProxy) {
            buildProxyUrl(appCtx, cleanUrl)
        } else {
            cleanUrl
        }
        currentEffectiveUrl = targetUrl

        if (looksLikeDirectPlayableVideo(cleanUrl) || forceProxy) {
            prepareExoPlayer(
                appCtx = appCtx,
                playbackUrl = targetUrl,
                rawOriginalUrl = cleanUrl,
                preferHls = looksLikeHlsStream(cleanUrl)
            )
        } else {
            // Non-direct embed / web stream fallback
            isResolvingStream = false
            useWebViewFallback = true
            isMediaPrepared = true
            if (shareVideoAudioEnabled) {
                applyShareVideoAudio(false)
            }
            if (isPlaying) {
                YouTubePlaybackService.startOrUpdate(appCtx, currentMediaTitle, true)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun prepareExoPlayer(
        appCtx: Context,
        playbackUrl: String,
        rawOriginalUrl: String,
        preferHls: Boolean
    ) {
        releaseExoPlayerOnly()
        isResolvingStream = true
        playbackErrorText = null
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
                    val dup = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                    val raw = ByteArray(remaining)
                    dup.get(raw)
                    val sr = pcmSampleRate
                    val ch = pcmChannelCount
                    val enc = pcmEncoding
                    if (queuedPcmChunks.get() > 24) return
                    queuedPcmChunks.incrementAndGet()
                    pcmExecutor.execute {
                        try {
                            dispatchPcmChunkToZego(raw, sr, ch, enc)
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

            val ua = resolveUserAgentForStream(rawOriginalUrl)
            val streamHeaders = VlessWsProxyEngine.buildMediaHeadersMap(rawOriginalUrl, ua)
            val effectiveUa = streamHeaders["User-Agent"] ?: ua
            val activeVless = VlessWsProxyEngine.getActiveVlessNode()
            val httpFactory: HttpDataSource.Factory = if (activeVless != null && VlessWsProxyEngine.isVlessWsTlsSupported(activeVless)) {
                OkHttpDataSource.Factory(
                    VlessWsProxyEngine.createVlessHttpClientForMedia(
                        cfg = activeVless,
                        extraHeaders = streamHeaders
                    )
                )
                    .setUserAgent(effectiveUa)
                    .setDefaultRequestProperties(streamHeaders)
            } else {
                DefaultHttpDataSource.Factory()
                    .setUserAgent(effectiveUa)
                    .setDefaultRequestProperties(streamHeaders)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(10000)
                    .setReadTimeoutMs(15000)
            }

            val mediaSourceFactory = if (preferHls) {
                HlsMediaSource.Factory(httpFactory)
            } else {
                DefaultMediaSourceFactory(httpFactory)
            }

            val player = ExoPlayer.Builder(appCtx, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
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
                            isResolvingStream = false
                            playbackErrorText = null
                            val durMs = player.duration
                            if (durMs > 0L && durMs != C.TIME_UNSET) {
                                totalDurationSec = durMs / 1000f
                            }
                            if (activeKind != MediaStreamRoomKind.TV) {
                                val isVodSeekable = !player.isCurrentMediaItemLive &&
                                    player.isCurrentMediaItemSeekable &&
                                    durMs > 1000L &&
                                    durMs != C.TIME_UNSET
                                if (isVodSeekable) {
                                    isLiveStream = false
                                } else if (player.isCurrentMediaItemLive) {
                                    isLiveStream = true
                                }
                            }
                            if (!isLiveStream && pendingSeekSec > 1.2f) {
                                val targetMs = (pendingSeekSec * 1000f).toLong()
                                player.seekTo(targetMs)
                                currentPositionSec = pendingSeekSec
                                pendingSeekSec = 0f
                            }
                            if (!isLiveStream && durMs > 4_000L && durMs != C.TIME_UNSET) {
                                val prefetchUrl = currentEffectiveUrl.ifBlank { currentStreamUrl }.trim()
                                if (prefetchUrl.startsWith("http://") || prefetchUrl.startsWith("https://")) {
                                    SeekPreviewFrameEngine.prefetchTimelineStoryboards(
                                        context = appContextRef,
                                        rawUrl = prefetchUrl,
                                        userAgent = resolveUserAgentForStream(prefetchUrl),
                                        durationSec = durMs / 1000f
                                    )
                                }
                            }
                            bumpPlaybackClock()
                        }
                        Player.STATE_BUFFERING -> {
                            if (!isMediaPrepared) isResolvingStream = true
                            bumpPlaybackClock()
                        }
                        Player.STATE_ENDED -> {
                            if (!isLiveStream) {
                                isPlaying = false
                                YouTubePlaybackService.startOrUpdate(appCtx, currentMediaTitle, false)
                            }
                            bumpPlaybackClock()
                        }
                    }
                }

                override fun onIsPlayingChanged(isCurrentlyPlaying: Boolean) {
                    if (exoPlayer !== player) return
                    bumpPlaybackClock()
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int
                ) {
                    if (exoPlayer !== player) return
                    bumpPlaybackClock()
                }

                override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                    if (exoPlayer !== player) return
                    playbackSpeed = playbackParameters.speed.coerceIn(0.25f, 4.0f)
                    bumpPlaybackClock()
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
                    Log.w(TAG, "ExoPlayer error for $playbackUrl: ${error.errorCodeName} - ${error.message}")
                    if (exoPlayer !== player) return
                    // 1. Try alternate extractor factory first if HLS vs Default mismatched (e.g. .ts or un-suffixed stream)
                    if (altFactoryAttemptedForUrl != playbackUrl) {
                        altFactoryAttemptedForUrl = playbackUrl
                        prepareExoPlayer(appCtx, playbackUrl, rawOriginalUrl, !preferHls)
                        return
                    }
                    // 2. Smart Auto-VLESS Recovery: if VLESS is not yet active (e.g. late-joining guest or protected portal like movie.vodu.me),
                    // fetch the authenticated VLESS nodes, activate the matching node, attach derived Referer/Origin, and retry directly over VLESS.
                    val currentVless = VlessWsProxyEngine.getActiveVlessNode()
                    if ((currentVless == null || !VlessWsProxyEngine.isVlessWsTlsSupported(currentVless)) &&
                        vlessFallbackAttemptedForUrl != rawOriginalUrl
                    ) {
                        vlessFallbackAttemptedForUrl = rawOriginalUrl
                        val wantedNodeId = pendingRequiredVlessNodeId.ifBlank {
                            VlessWsProxyEngine.getStreamHeaders(rawOriginalUrl)?.vlessNodeId.orEmpty()
                        }
                        CloudflareClient.fetchVlessNodes(appCtx) { ok, list, activeId, _ ->
                            val picked = if (ok) {
                                list.firstOrNull { wantedNodeId.isNotBlank() && it.id == wantedNodeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                    ?: list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                    ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                    ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                            } else null
                            mainHandler.post {
                                if (currentStreamUrl != rawOriginalUrl || isReleasedExplicitly) return@post
                                if (picked != null) {
                                    VlessWsProxyEngine.setActiveVlessNode(picked)
                                    val existingMeta = VlessWsProxyEngine.getStreamHeaders(rawOriginalUrl)
                                    if (existingMeta == null || existingMeta.referer.isBlank()) {
                                        val derivedOrigin = VlessWsProxyEngine.resolveOriginFromUrl(rawOriginalUrl)
                                        VlessWsProxyEngine.setStreamHeaders(
                                            rawOriginalUrl,
                                            VlessWsProxyEngine.StreamRequestHeaders(
                                                referer = existingMeta?.referer?.ifBlank { if (derivedOrigin.isNotBlank()) "$derivedOrigin/" else "" }.orEmpty(),
                                                origin = existingMeta?.origin?.ifBlank { derivedOrigin }.orEmpty(),
                                                userAgent = existingMeta?.userAgent?.ifBlank { resolveUserAgentForStream(rawOriginalUrl) }.orEmpty(),
                                                cookie = existingMeta?.cookie.orEmpty(),
                                                vlessNodeId = picked.id
                                            )
                                        )
                                    }
                                    altFactoryAttemptedForUrl = ""
                                    currentEffectiveUrl = rawOriginalUrl
                                    prepareExoPlayer(appCtx, rawOriginalUrl, rawOriginalUrl, looksLikeHlsStream(rawOriginalUrl))
                                } else {
                                    val proxyUrl = buildProxyUrl(appCtx, rawOriginalUrl)
                                    if (proxyUrl.isNotBlank() && proxyUrl != playbackUrl && proxyFallbackAttemptedForUrl != rawOriginalUrl) {
                                        proxyFallbackAttemptedForUrl = rawOriginalUrl
                                        altFactoryAttemptedForUrl = ""
                                        currentEffectiveUrl = proxyUrl
                                        prepareExoPlayer(appCtx, proxyUrl, rawOriginalUrl, looksLikeHlsStream(rawOriginalUrl))
                                    } else if (webViewFallbackAttemptedForUrl != rawOriginalUrl) {
                                        webViewFallbackAttemptedForUrl = rawOriginalUrl
                                        releaseExoPlayerOnly()
                                        isResolvingStream = false
                                        isMediaPrepared = true
                                        useWebViewFallback = true
                                        if (shareVideoAudioEnabled) applyShareVideoAudio(false)
                                    }
                                }
                            }
                        }
                        return
                    }
                    // 3. Auto-fallback to Cloudflare Worker proxy only if VLESS isn't required/active
                    val proxyUrl = buildProxyUrl(appCtx, rawOriginalUrl)
                    if (proxyUrl.isNotBlank() && proxyUrl != playbackUrl && proxyFallbackAttemptedForUrl != rawOriginalUrl) {
                        proxyFallbackAttemptedForUrl = rawOriginalUrl
                        altFactoryAttemptedForUrl = ""
                        currentEffectiveUrl = proxyUrl
                        prepareExoPlayer(appCtx, proxyUrl, rawOriginalUrl, looksLikeHlsStream(rawOriginalUrl))
                        return
                    }
                    // 4. Fallback to retained HLS.js/HTML5 WebView player for tricky web streams
                    if (webViewFallbackAttemptedForUrl != rawOriginalUrl) {
                        webViewFallbackAttemptedForUrl = rawOriginalUrl
                        releaseExoPlayerOnly()
                        isResolvingStream = false
                        isMediaPrepared = true
                        useWebViewFallback = true
                        if (shareVideoAudioEnabled) {
                            applyShareVideoAudio(false)
                        }
                        return
                    }
                    releaseExoPlayerOnly()
                    isResolvingStream = false
                    playbackErrorText = "تعذر تشغيل البث (${error.errorCodeName})"
                }
            })

            currentTextureView?.let { tv ->
                if (tv.isAvailable && tv.surfaceTexture != null) {
                    bindSurfaceTexture(player, tv.surfaceTexture!!)
                }
            } ?: currentSurfaceTexture?.let { st ->
                bindSurfaceTexture(player, st)
            }

            player.setMediaItem(MediaItem.fromUri(playbackUrl))
            if (!isLiveStream && pendingSeekSec > 1.2f) {
                player.seekTo((pendingSeekSec * 1000f).toLong())
            }
            player.playWhenReady = isPlaying
            if (isPlaying) {
                requestMediaAudioFocus(appCtx)
                YouTubePlaybackService.startOrUpdate(appCtx, currentMediaTitle, true)
            }
            player.prepare()
            exoPlayer = player
            startProgressLoop()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to init ExoPlayer: ${t.message}", t)
            releaseExoPlayerOnly()
            isResolvingStream = false
            useWebViewFallback = true
            isMediaPrepared = true
            if (shareVideoAudioEnabled) {
                applyShareVideoAudio(false)
            }
        }
    }

    private fun dispatchPcmChunkToZego(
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
                        if (activeKind != MediaStreamRoomKind.TV &&
                            !player.isCurrentMediaItemLive &&
                            player.isCurrentMediaItemSeekable &&
                            durMs > 1000L
                        ) {
                            isLiveStream = false
                        }
                    }
                    if (!isLiveStream && posMs >= 0L) {
                        val posSec = posMs / 1000f
                        if (pendingSeekSec > 1.5f && posSec < pendingSeekSec - 3f && isMediaPrepared) {
                            player.seekTo((pendingSeekSec * 1000f).toLong())
                        } else {
                            if (pendingSeekSec > 0f && kotlin.math.abs(posSec - pendingSeekSec) <= 3f) {
                                pendingSeekSec = 0f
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

    fun setFullscreenFill(enabled: Boolean) {
        if (fullscreenFillMode == enabled) return
        fullscreenFillMode = enabled
        currentTextureView?.let { tv ->
            if (lastVideoSizeWidth > 0 && lastVideoSizeHeight > 0) {
                applyTextureAspectRatio(tv, lastVideoSizeWidth, lastVideoSizeHeight)
            }
        }
    }

    fun applyTextureAspectRatio(tv: TextureView, videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val viewWidth = tv.width.toFloat()
        val viewHeight = tv.height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f) return
        if (fullscreenFillMode) {
            // Identity transform fills 100% of the rotated screen edge-to-edge without cropping subtitles
            tv.setTransform(Matrix())
            return
        }
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewWidth / viewHeight
        val sx = if (videoAspect > viewAspect) 1f else videoAspect / viewAspect
        val sy = if (videoAspect > viewAspect) viewAspect / videoAspect else 1f
        val matrix = Matrix()
        matrix.setScale(sx, sy, viewWidth / 2f, viewHeight / 2f)
        tv.setTransform(matrix)
    }

    fun attachTextureView(textureView: TextureView) {
        currentTextureView = textureView
        if (textureView.isAvailable) {
            textureView.surfaceTexture?.let { st ->
                bindSurfaceTexture(exoPlayer, st)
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

    fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        if (currentSurfaceTexture === st) {
            try { exoPlayer?.clearVideoSurface(currentVideoSurface) } catch (_: Throwable) {}
            try { currentVideoSurface?.release() } catch (_: Throwable) {}
            currentVideoSurface = null
            currentSurfaceTexture = null
        }
        return true
    }

    fun detachTextureView(textureView: TextureView) {
        val st = try { textureView.surfaceTexture } catch (_: Throwable) { null }
        if (currentTextureView === textureView) {
            currentTextureView = null
        }
        if (st != null && currentSurfaceTexture === st) {
            try { exoPlayer?.clearVideoSurface(currentVideoSurface) } catch (_: Throwable) {}
            try { currentVideoSurface?.release() } catch (_: Throwable) {}
            currentVideoSurface = null
            currentSurfaceTexture = null
        }
    }

    private val previewFrameCache = LruCache<Int, Bitmap>(24)
    @Volatile private var previewCacheUrl: String = ""

    fun grabCurrentBitmapPreview(): Bitmap? {
        return try {
            val tv = currentTextureView ?: return null
            if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) return null
            tv.getBitmap(160, 90)
        } catch (_: Throwable) {
            null
        }
    }

    fun getCachedNearestPreviewFrameAtSec(targetSec: Float): Bitmap? {
        val effUrl = currentEffectiveUrl.trim()
        val origUrl = currentStreamUrl.trim()
        if (effUrl.startsWith("http://") || effUrl.startsWith("https://")) {
            SeekPreviewFrameEngine.findNearestCachedFrame(effUrl, targetSec, maxDeltaSec = 180)?.let { return it }
        }
        if (origUrl != effUrl && (origUrl.startsWith("http://") || origUrl.startsWith("https://"))) {
            SeekPreviewFrameEngine.findNearestCachedFrame(origUrl, targetSec, maxDeltaSec = 180)?.let { return it }
        }
        return null
    }

    suspend fun grabPreviewFrameAtSec(targetSec: Float): Bitmap? {
        val effUrl = currentEffectiveUrl.trim()
        val origUrl = currentStreamUrl.trim()
        val hasVodDuration = withContext(Dispatchers.Main.immediate) {
            runCatching { (exoPlayer?.duration ?: 0L) > 1_500L }.getOrDefault(false)
        }
        if ((isLiveStream && !hasVodDuration) || (effUrl.isBlank() && origUrl.isBlank())) {
            return null
        }
        val ua = resolveUserAgentForStream(effUrl.ifBlank { origUrl })
        val candidates = buildList {
            if (effUrl.startsWith("http://") || effUrl.startsWith("https://")) add(effUrl)
            if (origUrl != effUrl && (origUrl.startsWith("http://") || origUrl.startsWith("https://"))) add(origUrl)
        }
        for (url in candidates) {
            val bmp = SeekPreviewFrameEngine.getFrameFromStream(
                context = appContextRef,
                rawUrl = url,
                userAgent = ua,
                targetSec = targetSec
            )
            if (bmp != null && !bmp.isRecycled) return bmp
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

    fun detachRetainedWebView(webView: WebView?) {
        if (webView == null) return
        try {
            (webView.parent as? ViewGroup)?.removeView(webView)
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

    @Volatile private var lastWebViewReportRealtimeMs: Long = 0L
    @Volatile private var lastWebViewPosMs: Long = 0L

    fun updateWebViewReportedTime(currSec: Float, durSec: Float) {
        if (durSec > 5f && durSec.isFinite() && activeKind != MediaStreamRoomKind.TV) {
            isLiveStream = false
            totalDurationSec = durSec
        }
        if (isLiveStream) return
        if (pendingSeekSec > 2f && currSec < pendingSeekSec - 3f) {
            evaluateJsInRetainedWebView("if (typeof seekTo === 'function') { seekTo($pendingSeekSec); }")
        } else {
            if (pendingSeekSec > 0f && kotlin.math.abs(currSec - pendingSeekSec) <= 3f) {
                pendingSeekSec = 0f
            }
            val nowRt = android.os.SystemClock.elapsedRealtime()
            val newPosMs = (currSec.coerceAtLeast(0f) * 1000f).toLong()
            val predictedMs = if (lastWebViewReportRealtimeMs > 0L && isPlaying) {
                lastWebViewPosMs + ((nowRt - lastWebViewReportRealtimeMs).coerceIn(0L, 4000L) * getPlaybackSpeedSafe()).toLong()
            } else {
                newPosMs
            }
            currentPositionSec = currSec.coerceAtLeast(0f)
            lastWebViewPosMs = newPosMs
            lastWebViewReportRealtimeMs = nowRt
            if (kotlin.math.abs(newPosMs - predictedMs) > 420L) {
                bumpPlaybackClock()
            }
        }
        if (durSec > 0f) totalDurationSec = durSec
    }

    fun getPlaybackSpeedSafe(): Float = playbackSpeed.coerceIn(0.25f, 4.0f)

    fun isActivelyPlaying(): Boolean {
        val player = exoPlayer
        if (player != null && !useWebViewFallback) {
            return try {
                player.isPlaying
            } catch (_: Throwable) {
                isPlaying
            }
        }
        return isPlaying && !isResolvingStream
    }

    fun getExactPlaybackPositionMs(): Long {
        val player = exoPlayer
        if (player != null && !useWebViewFallback) {
            return try {
                player.currentPosition.coerceAtLeast(0L)
            } catch (_: Throwable) {
                (currentPositionSec * 1000f).toLong().coerceAtLeast(0L)
            }
        }
        val baseMs = if (lastWebViewReportRealtimeMs > 0L) {
            lastWebViewPosMs
        } else {
            (currentPositionSec * 1000f).toLong().coerceAtLeast(0L)
        }
        if (!useWebViewFallback || !isPlaying || lastWebViewReportRealtimeMs <= 0L) {
            return baseMs
        }
        val elapsed = (android.os.SystemClock.elapsedRealtime() - lastWebViewReportRealtimeMs).coerceIn(0L, 3500L)
        val totalMs = if (totalDurationSec > 1f) (totalDurationSec * 1000f).toLong() else Long.MAX_VALUE
        return (baseMs + (elapsed * getPlaybackSpeedSafe()).toLong()).coerceAtMost(totalMs)
    }

    fun setPlaybackPlaying(context: Context, play: Boolean, fromSystemInterrupt: Boolean = false) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        if (!fromSystemInterrupt) {
            wasPlayingBeforeVoipCall = false
        }
        isPlaying = play
        if (play) {
            requestMediaAudioFocus(appCtx)
            if (currentStreamUrl.isNotBlank()) {
                YouTubePlaybackService.startOrUpdate(appCtx, currentMediaTitle, true)
            }
        } else {
            if (currentStreamUrl.isNotBlank()) {
                YouTubePlaybackService.startOrUpdate(appCtx, currentMediaTitle, false)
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
            lastWebViewReportRealtimeMs = android.os.SystemClock.elapsedRealtime()
            lastWebViewPosMs = (currentPositionSec * 1000f).toLong().coerceAtLeast(0L)
            if (play) {
                evaluateJsInRetainedWebView("if (typeof playVideo === 'function') { playVideo(); }")
            } else {
                evaluateJsInRetainedWebView("if (typeof pauseVideo === 'function') { pauseVideo(); }")
            }
        }
        bumpPlaybackClock()
    }

    fun seekTo(targetSec: Float) {
        if (isLiveStream) return
        val safeSec = targetSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
        currentPositionSec = safeSec
        pendingSeekSec = safeSec
        lastWebViewPosMs = (safeSec * 1000f).toLong()
        lastWebViewReportRealtimeMs = android.os.SystemClock.elapsedRealtime()
        val player = exoPlayer
        if (player != null && !useWebViewFallback) {
            if (isMediaPrepared) {
                try {
                    player.seekTo((safeSec * 1000f).toLong())
                    pendingSeekSec = 0f
                } catch (_: Throwable) {}
            }
        } else {
            evaluateJsInRetainedWebView("if (typeof seekTo === 'function') { seekTo($safeSec); }")
        }
        bumpPlaybackClock()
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
        currentStreamUrl = ""
        currentEffectiveUrl = ""
        currentMediaTitle = "بانتظار اختيار البث"
        currentPosterUrl = ""
        useWebViewFallback = false
        isResolvingStream = false
        playbackErrorText = null
        currentPositionSec = 0f
        totalDurationSec = 100f
        pendingSeekSec = 0f
        proxyFallbackAttemptedForUrl = ""
        altFactoryAttemptedForUrl = ""
        webViewFallbackAttemptedForUrl = ""
    }
}
