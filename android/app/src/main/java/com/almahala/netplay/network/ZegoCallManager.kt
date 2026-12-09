package com.almahala.netplay.network

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import im.zego.zegoexpress.ZegoExpressEngine
import im.zego.zegoexpress.callback.IZegoEventHandler
import im.zego.zegoexpress.constants.ZegoAudioDeviceMode
import im.zego.zegoexpress.constants.ZegoPlayerState
import im.zego.zegoexpress.constants.ZegoPublisherState
import im.zego.zegoexpress.constants.ZegoRemoteDeviceState
import im.zego.zegoexpress.constants.ZegoRoomStateChangedReason
import im.zego.zegoexpress.constants.ZegoScenario
import im.zego.zegoexpress.constants.ZegoUpdateType
import im.zego.zegoexpress.constants.ZegoViewMode
import im.zego.zegoexpress.entity.ZegoCanvas
import im.zego.zegoexpress.entity.ZegoEngineProfile
import im.zego.zegoexpress.entity.ZegoRoomConfig
import im.zego.zegoexpress.entity.ZegoStream
import im.zego.zegoexpress.entity.ZegoUser
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * ZegoCallManager: Unified Voice & Video Engine for Al-Mahalla 1-to-1 Calls
 * and Watch-Party Rooms (YouTube / Movies / TV Channels).
 */
object ZegoCallManager {
    private const val TAG = "ZegoCallManager"
    private const val DEFAULT_APP_ID = 1477087305L
    private const val DEFAULT_APP_SIGN = "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d"
    private const val PREFS_NAME = "zego_cfg_cache"

    private enum class RoomLoginState { IDLE, LOGGING_IN, LOGGED_IN }

    private var zegoEngine: ZegoExpressEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isInitialized = AtomicBoolean(false)
    private val isInitializing = AtomicBoolean(false)
    private val initLock = Any()
    private val pendingInitCallbacks = mutableListOf<(Boolean) -> Unit>()

    @Volatile private var currentRoomId: String = ""
    @Volatile private var loggedInRoomId: String = ""
    @Volatile private var roomLoginState: RoomLoginState = RoomLoginState.IDLE
    @Volatile private var currentSafeUserId: String = ""
    @Volatile private var currentDisplayName: String = ""
    @Volatile private var isWatchPartyMode: Boolean = false
    @Volatile private var initializedForWatchParty: Boolean? = null
    @Volatile private var initializedForVideo: Boolean? = null
    @Volatile private var lastWatchPartyRoomInit: String = ""
    @Volatile private var isStealthSession: Boolean = false
    @Volatile private var currentAudioDeviceMode: ZegoAudioDeviceMode? = null
    @Volatile private var isIntentionalLogout: Boolean = false
    @Volatile private var loginRetryCount: Int = 0

    // 1-to-1 Call publish targets
    @Volatile private var pendingPublishRoomId: String? = null
    @Volatile private var pendingPublishStreamId: String? = null
    @Volatile private var pendingMicUnmute: Boolean = false

    // Watch-Party independent tracks (Mic Walkie-Talkie & Room Camera)
    private val isWatchPartyAudioOn = AtomicBoolean(false)
    private val isWatchPartyCameraOn = AtomicBoolean(false)

    private val isPublishing = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isSpeakerOn = AtomicBoolean(false)
    private val isCameraOn = AtomicBoolean(false)
    private val isFrontCamera = AtomicBoolean(true)
    private val ansEnabled = AtomicBoolean(true)
    private val aecEnabled = AtomicBoolean(true)
    private val agcEnabled = AtomicBoolean(true)

    private var appContextRef: Context? = null

    // Observable Compose state so UI rebinds immediately on room/stream/video changes
    var watchPartyStreamRevision by mutableIntStateOf(0)
        private set
    var isRemoteVideoEnabledState by mutableStateOf(false)
        private set

    // 1-to-1 video views & bound caches
    @Volatile private var localVideoView: TextureView? = null
    @Volatile private var attachedLocalSurface: TextureView? = null
    @Volatile private var isPreviewActive: Boolean = false
    @Volatile private var remoteVideoView: TextureView? = null
    @Volatile private var attachedRemoteSurface: TextureView? = null
    @Volatile private var attachedRemoteStreamId: String? = null
    @Volatile private var activeRemoteStreamId: String? = null
    @Volatile private var isRemoteVideoOn: Boolean = false
    @Volatile private var isCurrentCallVideoMode: Boolean = false

    // Watch-Party multi-participant video views & streams
    @Volatile private var watchPartyLocalView: TextureView? = null
    private val watchPartyRemoteViews = ConcurrentHashMap<String, TextureView>()
    private val remoteUserStreams = ConcurrentHashMap<String, String>() // normalized uid -> streamId
    private val remoteStreamToUser = ConcurrentHashMap<String, String>() // streamId -> normalized uid
    private val mutedRemoteUsers = ConcurrentHashMap.newKeySet<String>()
    private val watchPartyBoundStreams = ConcurrentHashMap<String, Pair<String, TextureView?>>()
    private val playingStreamHasCanvas = ConcurrentHashMap<String, Boolean>()
    private val playingStreamViewIds = ConcurrentHashMap<String, Int>()
    private val activePlayingStreams = ConcurrentHashMap.newKeySet<String>()
    private val remoteCameraOpenKeys = ConcurrentHashMap<String, Boolean>()
    private val remoteVideoReadyKeys = ConcurrentHashMap<String, Boolean>()
    private val remoteVideoReadyStreams = ConcurrentHashMap.newKeySet<String>()

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun bumpWatchPartyRevision() {
        runOnMain {
            watchPartyStreamRevision++
        }
    }

    var onCallConnected: (() -> Unit)? = null
    var onCallDisconnected: ((String) -> Unit)? = null
    var onRemoteUserJoined: ((String) -> Unit)? = null
    var onRemoteUserLeft: ((String) -> Unit)? = null
    var onRemoteStreamActiveChanged: ((Boolean) -> Unit)? = null
    var onRemoteVideoEnabledChanged: ((Boolean) -> Unit)? = null
    var onRemoteCameraStreamChanged: ((String, Boolean) -> Unit)? = null

    fun isRemoteStreamActive(): Boolean = activeRemoteStreamId != null

    fun isRemoteVideoEnabled(): Boolean = isRemoteVideoOn

    fun hasWatchPartyRemoteStream(userId: String): Boolean = findRemoteStreamIdForUser(userId) != null

    fun isWatchPartyRemoteCameraOpen(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val cleanKey = normalizeKey(sanitizeId(userId, "u"))
        if (remoteCameraOpenKeys[cleanKey] == true || remoteCameraOpenKeys[rawKey] == true) return true
        val streamId = findRemoteStreamIdForUser(userId) ?: return false
        return remoteVideoReadyStreams.contains(streamId)
    }

    fun isWatchPartyVideoReady(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val cleanKey = normalizeKey(sanitizeId(userId, "u"))
        if (remoteVideoReadyKeys[cleanKey] == true || remoteVideoReadyKeys[rawKey] == true) return true
        val streamId = findRemoteStreamIdForUser(userId) ?: return false
        return remoteVideoReadyStreams.contains(streamId)
    }

    private fun normalizeKey(raw: String): String = raw.trim().lowercase()

    private fun sanitizeId(raw: String, prefix: String, maxLen: Int = 48): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_]"), "_").trim('_')
        if (cleaned.isEmpty()) {
            return "${prefix}_${abs(raw.hashCode().toLong())}".take(maxLen)
        }
        if (cleaned.length <= maxLen) return cleaned
        val hashPart = abs(cleaned.hashCode().toLong()).toString(36).take(7)
        val tailPart = cleaned.takeLast(10)
        val headLen = (maxLen - hashPart.length - tailPart.length - 2).coerceAtLeast(6)
        val headPart = cleaned.take(headLen)
        return "${headPart}_${hashPart}_${tailPart}"
    }

    private fun buildStreamId(safeRoomId: String, safeUserId: String): String {
        val raw = "s_${safeRoomId}_${safeUserId}"
        return if (raw.length <= 96) raw else sanitizeId(raw, "s", 96)
    }

    private fun findRemoteStreamIdForUser(userId: String): String? {
        if (userId.isBlank()) return null
        val rawKey = normalizeKey(userId)
        val cleanKey = normalizeKey(sanitizeId(userId, "u"))
        return remoteUserStreams[cleanKey]
            ?: remoteUserStreams[rawKey]
            ?: remoteUserStreams.entries.firstOrNull { (k, v) ->
                k == cleanKey ||
                    k == rawKey ||
                    v.endsWith("_$cleanKey", ignoreCase = true) ||
                    v.endsWith("_$rawKey", ignoreCase = true)
            }?.value
    }

    private fun hasRecordAudioPermission(context: Context?): Boolean {
        val ctx = context ?: appContextRef ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasCameraPermission(context: Context?): Boolean {
        val ctx = context ?: appContextRef ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    private fun logPermissionDiagnostics(stage: String, context: Context?) {
        val ctx = context ?: appContextRef ?: return
        val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        @Suppress("DEPRECATION")
        val spk = am?.isSpeakerphoneOn
        Log.d(
            TAG,
            "[ANDROID-PERM] $stage | micPerm=$hasMic camPerm=$hasCam audioMode=${am?.mode} micMute=${am?.isMicrophoneMute} speaker=$spk"
        )
    }

    private fun preferredCallAudioDeviceMode(): ZegoAudioDeviceMode {
        return try {
            ZegoAudioDeviceMode.COMMUNICATION
        } catch (_: Throwable) {
            ZegoAudioDeviceMode.AUTO
        }
    }

    /**
     * Only update Zego AudioDeviceMode when transitioning into a room cleanly while idle.
     */
    private fun ensureAudioDeviceModeWhenIdle(engine: ZegoExpressEngine, targetMode: ZegoAudioDeviceMode) {
        if (currentAudioDeviceMode != targetMode &&
            loggedInRoomId.isEmpty() &&
            !isPublishing.get() &&
            remoteUserStreams.isEmpty()
        ) {
            try {
                engine.setAudioDeviceMode(targetMode)
                currentAudioDeviceMode = targetMode
                Log.d(TAG, "[ZEGO-PUBLISH] AudioDeviceMode set to $targetMode")
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setAudioDeviceMode warning ($targetMode): ${e.message}")
                if (targetMode != ZegoAudioDeviceMode.AUTO) {
                    try {
                        engine.setAudioDeviceMode(ZegoAudioDeviceMode.AUTO)
                        currentAudioDeviceMode = ZegoAudioDeviceMode.AUTO
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun applyVoiceAudioSettings(engine: ZegoExpressEngine, speaker: Boolean) {
        try {
            engine.enableAEC(aecEnabled.get())
            engine.enableANS(ansEnabled.get())
            engine.enableAGC(agcEnabled.get())
        } catch (_: Throwable) {}
        try {
            engine.setCaptureVolume(100)
            engine.muteSpeaker(false)
            engine.muteAllPlayStreamAudio(false)
            engine.muteAllPlayStreamVideo(false)
            engine.setAudioRouteToSpeaker(speaker)
        } catch (_: Throwable) {}
        try {
            val am = appContextRef?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMicrophoneMute = false
        } catch (_: Throwable) {}
    }

    private fun buildCanvas(view: TextureView): ZegoCanvas {
        return ZegoCanvas(view).apply {
            viewMode = ZegoViewMode.ASPECT_FILL
        }
    }

    /**
     * Never attach ZegoCanvas before TextureView has a valid SurfaceTexture,
     * and never overwrite Zego's internal SurfaceTextureListener once TextureView is available.
     */
    private fun whenTextureReady(
        view: TextureView,
        tag: String,
        onReady: (TextureView) -> Unit
    ) {
        if (view.isAvailable && view.surfaceTexture != null) {
            onReady(view)
            return
        }
        Log.d(TAG, "[ZEGO-PLAY] Waiting for SurfaceTexture before binding ($tag)")
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (view.surfaceTextureListener === this) {
                    view.surfaceTextureListener = null
                }
                Log.d(TAG, "[ZEGO-PLAY] SurfaceTexture available ($tag ${width}x${height}) -> binding Zego canvas")
                runOnMain { onReady(view) }
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
    }

    private fun bindLocalPreviewSafe(engine: ZegoExpressEngine, view: TextureView, isWatchParty: Boolean) {
        whenTextureReady(view, if (isWatchParty) "watchPartyLocal" else "callLocal") { readyView ->
            try {
                val targetHolder = if (isWatchParty) watchPartyLocalView else localVideoView
                val wantCam = if (isWatchParty) isWatchPartyCameraOn.get() else isCameraOn.get()
                if (targetHolder !== readyView || !wantCam || !hasCameraPermission(appContextRef)) {
                    return@whenTextureReady
                }
                if (attachedLocalSurface === readyView && isPreviewActive && readyView.isAvailable) {
                    return@whenTextureReady
                }
                engine.useFrontCamera(isFrontCamera.get())
                engine.enableCamera(true)
                engine.mutePublishStreamVideo(false)
                engine.startPreview(buildCanvas(readyView))
                attachedLocalSurface = readyView
                isPreviewActive = true
                Log.d(TAG, "[ZEGO-PUBLISH] Local preview bound (watchParty=$isWatchParty, front=${isFrontCamera.get()})")
            } catch (e: Throwable) {
                Log.e(TAG, "[ZEGO-ERROR] bindLocalPreviewSafe failed: ${e.message}", e)
            }
        }
    }

    private fun playRemoteStreamSafe(
        engine: ZegoExpressEngine,
        streamId: String,
        remoteUserId: String,
        forceRebind: Boolean = false
    ) {
        val rawKey = normalizeKey(remoteUserId)
        val cleanKey = normalizeKey(sanitizeId(remoteUserId, "u"))
        val isUserMuted = mutedRemoteUsers.contains(cleanKey) || mutedRemoteUsers.contains(rawKey)
        try {
            val view = if (isWatchPartyMode) {
                watchPartyRemoteViews[cleanKey] ?: watchPartyRemoteViews[rawKey]
            } else {
                remoteVideoView
            }

            if (view != null && (!view.isAvailable || view.surfaceTexture == null)) {
                // Start audio immediately (no canvas) if not playing yet, and bind video once SurfaceTexture is ready
                if (!activePlayingStreams.contains(streamId)) {
                    engine.startPlayingStream(streamId)
                    activePlayingStreams.add(streamId)
                    playingStreamHasCanvas[streamId] = false
                    playingStreamViewIds.remove(streamId)
                    Log.d(TAG, "[ZEGO-PLAY] Started audio-first playback for $streamId while SurfaceTexture initializes")
                }
                engine.muteSpeaker(false)
                engine.muteAllPlayStreamAudio(false)
                engine.muteAllPlayStreamVideo(false)
                engine.mutePlayStreamAudio(streamId, isUserMuted)
                engine.mutePlayStreamVideo(streamId, false)
                engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
                engine.setAudioRouteToSpeaker(isSpeakerOn.get())

                whenTextureReady(view, "remote_$cleanKey") { readyView ->
                    val currentTarget = if (isWatchPartyMode) {
                        watchPartyRemoteViews[cleanKey] ?: watchPartyRemoteViews[rawKey]
                    } else {
                        remoteVideoView
                    }
                    if (currentTarget === readyView && remoteUserStreams.values.contains(streamId)) {
                        playRemoteStreamSafe(engine, streamId, remoteUserId, forceRebind = true)
                    }
                }
                return
            }

            val viewIdentity = view?.let { System.identityHashCode(it) } ?: 0
            val hadCanvas = playingStreamHasCanvas[streamId] == true
            val prevViewId = playingStreamViewIds[streamId] ?: 0
            val alreadyPlaying = activePlayingStreams.contains(streamId)
            val canvasChanged = (view != null && (!hadCanvas || prevViewId != viewIdentity)) ||
                (view == null && hadCanvas)

            if (!forceRebind && alreadyPlaying && !canvasChanged) {
                engine.muteSpeaker(false)
                engine.muteAllPlayStreamAudio(false)
                engine.muteAllPlayStreamVideo(false)
                engine.mutePlayStreamAudio(streamId, isUserMuted)
                engine.mutePlayStreamVideo(streamId, false)
                engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
                engine.setAudioRouteToSpeaker(isSpeakerOn.get())
                return
            }

            // Crucial Zego fix: stopPlayingStream before switching canvas/no-canvas or rebinding a TextureView
            if (alreadyPlaying && (canvasChanged || forceRebind)) {
                try {
                    engine.stopPlayingStream(streamId)
                } catch (_: Throwable) {}
            }

            if (view != null) {
                engine.startPlayingStream(streamId, buildCanvas(view))
                activePlayingStreams.add(streamId)
                playingStreamHasCanvas[streamId] = true
                playingStreamViewIds[streamId] = viewIdentity
                if (isWatchPartyMode) {
                    watchPartyBoundStreams[cleanKey] = Pair(streamId, view)
                } else {
                    attachedRemoteSurface = view
                    attachedRemoteStreamId = streamId
                }
                Log.d(TAG, "[ZEGO-PLAY] startPlayingStream($streamId, canvas=${viewIdentity}) muted=$isUserMuted user=$remoteUserId")
            } else {
                engine.startPlayingStream(streamId)
                activePlayingStreams.add(streamId)
                playingStreamHasCanvas[streamId] = false
                playingStreamViewIds.remove(streamId)
                if (isWatchPartyMode) {
                    watchPartyBoundStreams[cleanKey] = Pair(streamId, null)
                } else {
                    attachedRemoteSurface = null
                    attachedRemoteStreamId = streamId
                }
                Log.d(TAG, "[ZEGO-PLAY] startPlayingStream($streamId, audio-only) muted=$isUserMuted user=$remoteUserId")
            }

            engine.muteSpeaker(false)
            engine.muteAllPlayStreamAudio(false)
            engine.muteAllPlayStreamVideo(false)
            engine.mutePlayStreamAudio(streamId, isUserMuted)
            engine.mutePlayStreamVideo(streamId, false)
            engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
            engine.setAudioRouteToSpeaker(isSpeakerOn.get())
        } catch (e: Throwable) {
            Log.e(TAG, "[ZEGO-ERROR] playRemoteStreamSafe failed ($streamId): ${e.message}", e)
        }
    }

    fun attachLocalVideoView(view: TextureView?) {
        localVideoView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view != null && isCameraOn.get() && hasCameraPermission(appContextRef)) {
                    bindLocalPreviewSafe(engine, view, isWatchParty = false)
                } else if (view == null && localVideoView == null && !isCameraOn.get() && !isWatchPartyCameraOn.get()) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.stopPreview()
                } else if (view == null && localVideoView == null) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] attachLocalVideoView warning: ${e.message}")
            }
        }
    }

    fun attachRemoteVideoView(view: TextureView?) {
        remoteVideoView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                val streamId = activeRemoteStreamId ?: run {
                    if (view == null && remoteVideoView == null) {
                        attachedRemoteSurface = null
                        attachedRemoteStreamId = null
                    }
                    return@runOnMain
                }
                if (view != null) {
                    val sameSurface = attachedRemoteSurface === view &&
                        attachedRemoteStreamId == streamId &&
                        playingStreamHasCanvas[streamId] == true &&
                        view.isAvailable
                    if (sameSurface) {
                        return@runOnMain
                    }
                    val uid = remoteStreamToUser[streamId].orEmpty()
                    playRemoteStreamSafe(engine, streamId, uid, forceRebind = false)
                } else if (remoteVideoView == null) {
                    val uid = remoteStreamToUser[streamId].orEmpty()
                    playRemoteStreamSafe(engine, streamId, uid, forceRebind = false)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] attachRemoteVideoView warning: ${e.message}")
            }
        }
    }

    fun attachWatchPartyLocalView(view: TextureView?) {
        watchPartyLocalView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view != null && isWatchPartyCameraOn.get() && hasCameraPermission(appContextRef)) {
                    bindLocalPreviewSafe(engine, view, isWatchParty = true)
                } else if (view == null && watchPartyLocalView == null && !isWatchPartyCameraOn.get() && !isCameraOn.get()) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.stopPreview()
                } else if (view == null && watchPartyLocalView == null) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.stopPreview()
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] attachWatchPartyLocalView warning: ${e.message}")
            }
        }
    }

    fun attachWatchPartyRemoteView(userId: String, view: TextureView?) {
        if (userId.isBlank()) return
        val rawKey = normalizeKey(userId)
        val cleanKey = normalizeKey(sanitizeId(userId, "u"))
        if (view != null) {
            watchPartyRemoteViews[cleanKey] = view
            watchPartyRemoteViews[rawKey] = view
        } else {
            watchPartyRemoteViews.remove(cleanKey)
            watchPartyRemoteViews.remove(rawKey)
        }
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                // If a newer view was attached on the next Compose frame before this runnable ran, ignore null release
                if (view == null && (watchPartyRemoteViews[cleanKey] != null || watchPartyRemoteViews[rawKey] != null)) {
                    return@runOnMain
                }
                val streamId = findRemoteStreamIdForUser(userId)
                if (streamId == null) {
                    if (view != null) {
                        Log.d(TAG, "[ZEGO-PLAY] TextureView ready for $userId, awaiting Zego remote stream ADD")
                    }
                    return@runOnMain
                }
                val existing = watchPartyBoundStreams[cleanKey]
                if (view != null &&
                    existing != null &&
                    existing.first == streamId &&
                    existing.second === view &&
                    playingStreamHasCanvas[streamId] == true &&
                    view.isAvailable
                ) {
                    return@runOnMain
                }
                playRemoteStreamSafe(engine, streamId, userId, forceRebind = false)
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] attachWatchPartyRemoteView warning ($userId): ${e.message}")
            }
        }
    }

    private fun dispatchInitCallbacks(success: Boolean) {
        val callbacks = synchronized(initLock) {
            isInitializing.set(false)
            val copy = pendingInitCallbacks.toList()
            pendingInitCallbacks.clear()
            copy
        }
        callbacks.forEach { cb ->
            try { cb(success) } catch (_: Throwable) {}
        }
    }

    /**
     * Initialize Zego Express Engine safely using cached/built-in credentials.
     * Avoids native destroyEngine/createEngine collision via safe async handoff when switching modes.
     */
    fun initEngine(
        context: Context,
        forWatchParty: Boolean = isWatchPartyMode,
        forVideoCall: Boolean = isCurrentCallVideoMode,
        callback: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx

        val needsModeRecreate = zegoEngine != null &&
            initializedForWatchParty != null &&
            initializedForWatchParty != forWatchParty &&
            loggedInRoomId.isEmpty() &&
            !isPublishing.get() &&
            remoteUserStreams.isEmpty()

        if (!needsModeRecreate && isInitialized.get() && zegoEngine != null) {
            callback?.invoke(true)
            return
        }

        val shouldStartInit = synchronized(initLock) {
            if (needsModeRecreate) {
                if (callback != null) pendingInitCallbacks.add(callback)
                isInitializing.compareAndSet(false, true)
            } else if (isInitialized.get() && zegoEngine != null) {
                false
            } else {
                if (callback != null) pendingInitCallbacks.add(callback)
                isInitializing.compareAndSet(false, true)
            }
        }

        if (!needsModeRecreate && isInitialized.get() && zegoEngine != null && !shouldStartInit) {
            synchronized(initLock) { pendingInitCallbacks.clear() }
            callback?.invoke(true)
            return
        }

        if (!shouldStartInit) return

        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedAppId = prefs.getLong("app_id", 0L)
        val cachedAppSign = prefs.getString("app_sign", "").orEmpty()
        val finalAppId = if (cachedAppId > 0L) cachedAppId else DEFAULT_APP_ID
        val finalAppSign = if (cachedAppSign.isNotBlank()) cachedAppSign else DEFAULT_APP_SIGN

        try {
            CloudflareClient.getZegoConfig(appCtx) { ok, srvId, srvSign ->
                if (ok && srvId > 0L && srvSign.isNotBlank()) {
                    prefs.edit().putLong("app_id", srvId).putString("app_sign", srvSign).apply()
                }
            }
        } catch (_: Throwable) {}

        val performCreate = {
            try {
                if (isInitialized.get() && zegoEngine != null) {
                    dispatchInitCallbacks(true)
                } else {
                    val app = (appCtx as? Application) ?: (context as? Application)
                    if (app == null) {
                        Log.e(TAG, "[ZEGO-ERROR] Application context unavailable for Zego init")
                        isInitialized.set(false)
                        dispatchInitCallbacks(false)
                    } else {
                        val targetScenario = if (forWatchParty) {
                            ZegoScenario.DEFAULT
                        } else {
                            ZegoScenario.STANDARD_VIDEO_CALL
                        }
                        val profile = ZegoEngineProfile().apply {
                            this.appID = finalAppId
                            this.appSign = finalAppSign
                            this.scenario = targetScenario
                            this.application = app
                        }

                        val created = ZegoExpressEngine.createEngine(profile, createZegoEventHandler())
                        zegoEngine = created
                        initializedForWatchParty = forWatchParty
                        initializedForVideo = forVideoCall
                        if (created != null) {
                            val initAudioMode = if (forWatchParty) ZegoAudioDeviceMode.GENERAL else preferredCallAudioDeviceMode()
                            try {
                                created.setAudioDeviceMode(initAudioMode)
                                currentAudioDeviceMode = initAudioMode
                            } catch (_: Throwable) {}
                        }
                        isInitialized.set(zegoEngine != null)
                        Log.d(
                            TAG,
                            "[ZEGO-PUBLISH] ZegoExpressEngine initialized=${isInitialized.get()} appId=$finalAppId watchParty=$forWatchParty scenario=$targetScenario"
                        )
                        dispatchInitCallbacks(isInitialized.get())
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "[ZEGO-ERROR] Failed to initialize Zego engine: ${e.message}", e)
                isInitialized.set(false)
                dispatchInitCallbacks(false)
            }
        }

        runOnMain {
            val mustRecreateNow = zegoEngine != null &&
                initializedForWatchParty != null &&
                initializedForWatchParty != forWatchParty &&
                loggedInRoomId.isEmpty() &&
                !isPublishing.get() &&
                remoteUserStreams.isEmpty()

            if (mustRecreateNow) {
                Log.d(TAG, "[ZEGO-PUBLISH] Recreating Zego engine for mode switch watchParty=$forWatchParty")
                try {
                    ZegoExpressEngine.destroyEngine(null)
                } catch (_: Throwable) {}
                zegoEngine = null
                isInitialized.set(false)
                currentAudioDeviceMode = null
                initializedForWatchParty = null
                activePlayingStreams.clear()
                playingStreamHasCanvas.clear()
                playingStreamViewIds.clear()
                mainHandler.postDelayed({ performCreate() }, 350L)
            } else {
                performCreate()
            }
        }
    }

    private fun createZegoEventHandler(): IZegoEventHandler {
        return object : IZegoEventHandler() {
            override fun onRoomStateChanged(
                roomID: String?,
                reason: ZegoRoomStateChangedReason?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                Log.d(TAG, "[ZEGO-PUBLISH] RoomStateChanged: room=$roomID reason=$reason err=$errorCode")
                runOnMain {
                    try {
                        if (errorCode == 0 && (reason == ZegoRoomStateChangedReason.LOGINED || reason == ZegoRoomStateChangedReason.RECONNECTED)) {
                            val joinedRoom = roomID ?: currentRoomId
                            if (currentRoomId.isEmpty() || joinedRoom != currentRoomId) {
                                return@runOnMain
                            }
                            loggedInRoomId = joinedRoom
                            roomLoginState = RoomLoginState.LOGGED_IN
                            loginRetryCount = 0

                            val engine = zegoEngine
                            if (engine != null) {
                                applyVoiceAudioSettings(engine, isSpeakerOn.get())
                                if (isWatchPartyMode) {
                                    syncWatchPartyPublishingOnMain(engine)
                                } else {
                                    val streamToPublish = pendingPublishStreamId
                                    val targetPublishRoom = pendingPublishRoomId
                                    if (streamToPublish != null && targetPublishRoom == joinedRoom) {
                                        val hasAudio = hasRecordAudioPermission(appContextRef)
                                        val hasCam = hasCameraPermission(appContextRef)
                                        val canPublishCam = isCameraOn.get() && hasCam
                                        logPermissionDiagnostics("onRoomStateChanged_1to1", appContextRef)
                                        try {
                                            if (hasAudio) {
                                                engine.enableAudioCaptureDevice(true)
                                                val shouldMuteMic = !pendingMicUnmute || isMicMuted.get()
                                                engine.muteMicrophone(shouldMuteMic)
                                                engine.mutePublishStreamAudio(shouldMuteMic)
                                                isMicMuted.set(shouldMuteMic)
                                                engine.setCaptureVolume(100)
                                            } else {
                                                engine.muteMicrophone(true)
                                                engine.mutePublishStreamAudio(true)
                                                isMicMuted.set(true)
                                            }
                                            if (canPublishCam) {
                                                engine.useFrontCamera(isFrontCamera.get())
                                                engine.enableCamera(true)
                                                engine.mutePublishStreamVideo(false)
                                                localVideoView?.let { tv ->
                                                    bindLocalPreviewSafe(engine, tv, isWatchParty = false)
                                                }
                                            } else {
                                                engine.enableCamera(false)
                                                engine.mutePublishStreamVideo(true)
                                                isPreviewActive = false
                                            }
                                            if ((hasAudio || canPublishCam) && !isPublishing.get()) {
                                                engine.startPublishingStream(streamToPublish)
                                                isPublishing.set(true)
                                                Log.d(
                                                    TAG,
                                                    "[ZEGO-PUBLISH] Started 1-to-1 stream=$streamToPublish audio=$hasAudio cam=$canPublishCam micMuted=${isMicMuted.get()}"
                                                )
                                            }
                                        } catch (pe: Throwable) {
                                            Log.e(TAG, "[ZEGO-ERROR] Deferred 1-to-1 stream publish error: ${pe.message}", pe)
                                        }
                                    }
                                }
                                // Re-bind any remote streams that arrived before LOGINED settled
                                remoteUserStreams.forEach { (uidKey, sId) ->
                                    playRemoteStreamSafe(engine, sId, uidKey, forceRebind = true)
                                }
                            }
                            onCallConnected?.invoke()
                        } else if (reason == ZegoRoomStateChangedReason.LOGOUT || reason == ZegoRoomStateChangedReason.KICK_OUT) {
                            if (roomID == null || roomID == loggedInRoomId || roomID == currentRoomId) {
                                loggedInRoomId = ""
                                roomLoginState = RoomLoginState.IDLE
                                isPublishing.set(false)
                            }
                            val wasIntentional = isIntentionalLogout
                            isIntentionalLogout = false
                            if (!wasIntentional && !isWatchPartyMode && roomID != null && currentRoomId.isNotEmpty() && roomID == currentRoomId) {
                                onCallDisconnected?.invoke("تم إنهاء جلسة Zego")
                            }
                        } else if (errorCode != 0 && roomID == currentRoomId && currentRoomId.isNotEmpty()) {
                            Log.e(TAG, "[ZEGO-ERROR] Room login failed error=$errorCode reason=$reason retry=$loginRetryCount")
                            roomLoginState = RoomLoginState.IDLE
                            if (loginRetryCount < 3) {
                                loginRetryCount++
                                val retryRoom = currentRoomId
                                val retryUid = currentSafeUserId
                                val retryName = currentDisplayName.ifBlank { retryUid }
                                val stealth = isStealthSession
                                mainHandler.postDelayed({
                                    val eg = zegoEngine ?: return@postDelayed
                                    if (currentRoomId == retryRoom && roomLoginState == RoomLoginState.IDLE && retryUid.isNotEmpty()) {
                                        try {
                                            roomLoginState = RoomLoginState.LOGGING_IN
                                            val cfg = ZegoRoomConfig().apply { isUserStatusNotify = !stealth }
                                            eg.loginRoom(retryRoom, ZegoUser(retryUid, retryName), cfg)
                                        } catch (re: Throwable) {
                                            Log.e(TAG, "[ZEGO-ERROR] Room retry login threw: ${re.message}")
                                            roomLoginState = RoomLoginState.IDLE
                                        }
                                    }
                                }, 900L * loginRetryCount)
                            }
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "[ZEGO-ERROR] onRoomStateChanged exception: ${e.message}", e)
                    }
                }
            }

            override fun onPublisherStateUpdate(
                streamID: String?,
                state: ZegoPublisherState?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                if (errorCode == 0) {
                    Log.d(TAG, "[ZEGO-PUBLISH] Publisher state: stream=$streamID state=$state err=0")
                } else {
                    Log.e(TAG, "[ZEGO-ERROR] Publisher error: stream=$streamID state=$state err=$errorCode")
                }
                if (errorCode == 0 && state == ZegoPublisherState.PUBLISHING) {
                    isPublishing.set(true)
                } else if (state == ZegoPublisherState.NO_PUBLISH && errorCode == 0) {
                    isPublishing.set(false)
                } else if (errorCode != 0 && streamID != null && streamID == pendingPublishStreamId && currentRoomId.isNotEmpty()) {
                    isPublishing.set(false)
                    mainHandler.postDelayed({
                        val eg = zegoEngine ?: return@postDelayed
                        if (pendingPublishStreamId == streamID && loggedInRoomId == currentRoomId) {
                            try {
                                if (isWatchPartyMode) {
                                    syncWatchPartyPublishingOnMain(eg)
                                } else if (hasRecordAudioPermission(appContextRef)) {
                                    applyVoiceAudioSettings(eg, isSpeakerOn.get())
                                    eg.enableAudioCaptureDevice(true)
                                    eg.muteMicrophone(isMicMuted.get())
                                    eg.mutePublishStreamAudio(isMicMuted.get())
                                    eg.setCaptureVolume(100)
                                    eg.startPublishingStream(streamID)
                                    isPublishing.set(true)
                                }
                            } catch (e: Throwable) {
                                Log.e(TAG, "[ZEGO-ERROR] Publisher retry failed: ${e.message}")
                            }
                        }
                    }, 800L)
                }
            }

            override fun onPlayerStateUpdate(
                streamID: String?,
                state: ZegoPlayerState?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                if (errorCode == 0) {
                    Log.d(TAG, "[ZEGO-PLAY] Player state: stream=$streamID state=$state err=0")
                } else {
                    Log.e(TAG, "[ZEGO-ERROR] Player error: stream=$streamID state=$state err=$errorCode")
                }
                if (errorCode == 0 && state == ZegoPlayerState.PLAYING && streamID != null) {
                    runOnMain {
                        try {
                            val eg = zegoEngine ?: return@runOnMain
                            val uid = remoteStreamToUser[streamID].orEmpty()
                            val isUserMuted = uid.isNotEmpty() && mutedRemoteUsers.contains(uid)
                            eg.muteSpeaker(false)
                            eg.muteAllPlayStreamAudio(false)
                            eg.muteAllPlayStreamVideo(false)
                            eg.mutePlayStreamAudio(streamID, isUserMuted)
                            eg.mutePlayStreamVideo(streamID, false)
                            eg.setPlayVolume(streamID, if (isUserMuted) 0 else 100)
                            eg.setAudioRouteToSpeaker(isSpeakerOn.get())
                        } catch (_: Throwable) {}
                    }
                } else if (errorCode != 0 && streamID != null && currentRoomId.isNotEmpty()) {
                    val uid = remoteStreamToUser[streamID]
                    if (uid != null && remoteUserStreams[uid] == streamID) {
                        mainHandler.postDelayed({
                            val eg = zegoEngine ?: return@postDelayed
                            if (remoteUserStreams[uid] == streamID && loggedInRoomId == currentRoomId) {
                                playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                            }
                        }, 900L)
                    }
                }
            }

            override fun onRemoteCameraStateUpdate(streamID: String?, state: ZegoRemoteDeviceState?) {
                if (streamID.isNullOrBlank() || streamID == pendingPublishStreamId) return
                val camOpen = state == ZegoRemoteDeviceState.OPEN
                Log.d(TAG, "[ZEGO-PLAY] Remote camera state: stream=$streamID state=$state camOpen=$camOpen watchParty=$isWatchPartyMode")
                runOnMain {
                    val uid = remoteStreamToUser[streamID].orEmpty()
                    if (!isWatchPartyMode) {
                        isRemoteVideoOn = camOpen
                        isRemoteVideoEnabledState = camOpen
                        try { onRemoteVideoEnabledChanged?.invoke(camOpen) } catch (_: Throwable) {}
                        if (camOpen) {
                            zegoEngine?.let { eg ->
                                eg.muteAllPlayStreamVideo(false)
                                eg.mutePlayStreamVideo(streamID, false)
                                playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                            }
                        }
                    } else if (uid.isNotBlank()) {
                        remoteCameraOpenKeys[uid] = camOpen
                        if (!camOpen) {
                            remoteVideoReadyKeys[uid] = false
                            remoteVideoReadyStreams.remove(streamID)
                        } else {
                            zegoEngine?.let { eg ->
                                eg.muteAllPlayStreamVideo(false)
                                eg.mutePlayStreamVideo(streamID, false)
                                if (watchPartyRemoteViews[uid] != null) {
                                    playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                                }
                            }
                        }
                        bumpWatchPartyRevision()
                    }
                    if (uid.isNotBlank()) {
                        try { onRemoteCameraStreamChanged?.invoke(uid, camOpen) } catch (_: Throwable) {}
                    }
                }
            }

            override fun onPlayerVideoSizeChanged(streamID: String?, width: Int, height: Int) {
                if (streamID.isNullOrBlank() || streamID == pendingPublishStreamId) return
                val hasVideoFrames = width > 0 && height > 0
                Log.d(TAG, "[ZEGO-PLAY] PlayerVideoSizeChanged: stream=$streamID ${width}x${height} watchParty=$isWatchPartyMode")
                runOnMain {
                    val uid = remoteStreamToUser[streamID].orEmpty()
                    if (!isWatchPartyMode && hasVideoFrames) {
                        if (!isRemoteVideoOn) {
                            isRemoteVideoOn = true
                            isRemoteVideoEnabledState = true
                            try { onRemoteVideoEnabledChanged?.invoke(true) } catch (_: Throwable) {}
                        }
                        if (remoteVideoView != null && attachedRemoteSurface !== remoteVideoView) {
                            zegoEngine?.let { eg ->
                                playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                            }
                        }
                    } else if (isWatchPartyMode) {
                        if (hasVideoFrames) {
                            remoteVideoReadyStreams.add(streamID)
                            if (uid.isNotBlank()) {
                                remoteCameraOpenKeys[uid] = true
                                remoteVideoReadyKeys[uid] = true
                                val attachedView = watchPartyRemoteViews[uid]
                                val viewId = attachedView?.let { System.identityHashCode(it) } ?: 0
                                if (attachedView != null && (playingStreamHasCanvas[streamID] != true || playingStreamViewIds[streamID] != viewId)) {
                                    zegoEngine?.let { eg ->
                                        playRemoteStreamSafe(eg, streamId = streamID, remoteUserId = uid, forceRebind = true)
                                    }
                                }
                            }
                        } else {
                            remoteVideoReadyStreams.remove(streamID)
                            if (uid.isNotBlank()) {
                                remoteVideoReadyKeys[uid] = false
                            }
                        }
                        bumpWatchPartyRevision()
                    }
                }
            }

            override fun onRoomStreamUpdate(
                roomID: String?,
                updateType: ZegoUpdateType?,
                streamList: ArrayList<ZegoStream>?,
                extendedData: JSONObject?
            ) {
                if (streamList == null) return
                if (roomID != null && currentRoomId.isNotEmpty() && roomID != currentRoomId) return
                val snapshot = streamList.toList()
                runOnMain {
                    for (stream in snapshot) {
                        val streamId = stream?.streamID ?: continue
                        val remoteUserId = stream.user?.userID ?: continue
                        if (streamId == pendingPublishStreamId || remoteUserId == currentSafeUserId) {
                            continue
                        }
                        val rawKey = normalizeKey(remoteUserId)
                        val cleanKey = normalizeKey(sanitizeId(remoteUserId, "u"))
                        if (updateType == ZegoUpdateType.ADD) {
                            Log.d(TAG, "[ZEGO-PLAY] Remote Zego stream ADD: streamId=$streamId remoteUserId=$remoteUserId")
                            activeRemoteStreamId = streamId
                            remoteUserStreams[cleanKey] = streamId
                            if (rawKey != cleanKey) {
                                remoteUserStreams[rawKey] = streamId
                            }
                            remoteStreamToUser[streamId] = cleanKey
                            zegoEngine?.let { eg ->
                                playRemoteStreamSafe(eg, streamId, remoteUserId, forceRebind = true)
                            }
                            if (!isWatchPartyMode && isCurrentCallVideoMode) {
                                isRemoteVideoOn = true
                                isRemoteVideoEnabledState = true
                                try { onRemoteVideoEnabledChanged?.invoke(true) } catch (_: Throwable) {}
                            }
                            if (isWatchPartyMode) {
                                bumpWatchPartyRevision()
                            }
                            try { onRemoteStreamActiveChanged?.invoke(true) } catch (_: Throwable) {}
                            try { onRemoteCameraStreamChanged?.invoke(remoteUserId, true) } catch (_: Throwable) {}
                            try { onRemoteUserJoined?.invoke(remoteUserId) } catch (_: Throwable) {}
                        } else if (updateType == ZegoUpdateType.DELETE) {
                            Log.d(TAG, "[ZEGO-PLAY] Remote Zego stream DELETE: streamId=$streamId remoteUserId=$remoteUserId")
                            remoteUserStreams.remove(cleanKey)
                            remoteUserStreams.remove(rawKey)
                            remoteStreamToUser.remove(streamId)
                            watchPartyBoundStreams.remove(cleanKey)
                            watchPartyBoundStreams.remove(rawKey)
                            playingStreamHasCanvas.remove(streamId)
                            playingStreamViewIds.remove(streamId)
                            activePlayingStreams.remove(streamId)
                            remoteCameraOpenKeys.remove(cleanKey)
                            remoteCameraOpenKeys.remove(rawKey)
                            remoteVideoReadyKeys.remove(cleanKey)
                            remoteVideoReadyKeys.remove(rawKey)
                            remoteVideoReadyStreams.remove(streamId)
                            if (attachedRemoteStreamId == streamId) {
                                attachedRemoteStreamId = null
                                attachedRemoteSurface = null
                            }
                            if (activeRemoteStreamId == streamId) {
                                activeRemoteStreamId = remoteUserStreams.values.firstOrNull()
                            }
                            if (activeRemoteStreamId == null) {
                                isRemoteVideoOn = false
                                isRemoteVideoEnabledState = false
                                try { onRemoteVideoEnabledChanged?.invoke(false) } catch (_: Throwable) {}
                            }
                            try { zegoEngine?.stopPlayingStream(streamId) } catch (_: Throwable) {}
                            if (isWatchPartyMode) {
                                bumpWatchPartyRevision()
                            }
                            try { onRemoteStreamActiveChanged?.invoke(activeRemoteStreamId != null) } catch (_: Throwable) {}
                            try { onRemoteCameraStreamChanged?.invoke(remoteUserId, false) } catch (_: Throwable) {}
                            try { onRemoteUserLeft?.invoke(remoteUserId) } catch (_: Throwable) {}
                        }
                    }
                }
            }
        }
    }

    private fun switchOutOfCurrentRoomIfNeeded(engine: ZegoExpressEngine, targetSafeRoomId: String) {
        val roomToLeave = currentRoomId.ifEmpty { loggedInRoomId }
        if (roomToLeave.isNotEmpty() && roomToLeave != targetSafeRoomId) {
            isIntentionalLogout = true
            try {
                if (isPublishing.get()) {
                    engine.stopPublishingStream()
                    isPublishing.set(false)
                }
                remoteUserStreams.values.distinct().toList().forEach { sId ->
                    try { engine.stopPlayingStream(sId) } catch (_: Throwable) {}
                }
                engine.stopPreview()
                engine.enableCamera(false)
                engine.muteMicrophone(true)
                engine.logoutRoom(roomToLeave)
            } catch (_: Throwable) {}
            remoteUserStreams.clear()
            remoteStreamToUser.clear()
            watchPartyBoundStreams.clear()
            playingStreamHasCanvas.clear()
            playingStreamViewIds.clear()
            activePlayingStreams.clear()
            remoteCameraOpenKeys.clear()
            remoteVideoReadyKeys.clear()
            remoteVideoReadyStreams.clear()
            activeRemoteStreamId = null
            loggedInRoomId = ""
            currentRoomId = ""
            roomLoginState = RoomLoginState.IDLE
            bumpWatchPartyRevision()
        }
    }

    private fun syncWatchPartyPublishingOnMain(engine: ZegoExpressEngine) {
        if (!isWatchPartyMode || isStealthSession) return
        if (loggedInRoomId.isEmpty() || loggedInRoomId != currentRoomId) {
            Log.d(
                TAG,
                "[ZEGO-PUBLISH] Watch-Party sync deferred: loginState=$roomLoginState loggedIn=$loggedInRoomId target=$currentRoomId"
            )
            return
        }

        val hasAudioPerm = hasRecordAudioPermission(appContextRef)
        val hasCamPerm = hasCameraPermission(appContextRef)
        val wantAudio = isWatchPartyAudioOn.get() && hasAudioPerm
        val wantCam = isWatchPartyCameraOn.get() && hasCamPerm

        val streamId = pendingPublishStreamId ?: buildStreamId(currentRoomId, currentSafeUserId)
        pendingPublishRoomId = currentRoomId
        pendingPublishStreamId = streamId

        logPermissionDiagnostics("syncWatchPartyPublishingOnMain", appContextRef)

        try {
            applyVoiceAudioSettings(engine, isSpeakerOn.get())
            if (wantAudio || wantCam) {
                if (hasAudioPerm) {
                    engine.enableAudioCaptureDevice(true)
                    engine.setCaptureVolume(100)
                }
                engine.muteMicrophone(!wantAudio)
                engine.mutePublishStreamAudio(!wantAudio)
                isMicMuted.set(!wantAudio)

                if (wantCam) {
                    engine.useFrontCamera(isFrontCamera.get())
                    engine.enableCamera(true)
                    engine.mutePublishStreamVideo(false)
                    isCameraOn.set(true)
                    watchPartyLocalView?.let { tv ->
                        bindLocalPreviewSafe(engine, tv, isWatchParty = true)
                    }
                } else {
                    engine.stopPreview()
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.enableCamera(false)
                    engine.mutePublishStreamVideo(true)
                    isCameraOn.set(false)
                }

                if (!isPublishing.get()) {
                    engine.startPublishingStream(streamId)
                    isPublishing.set(true)
                }
                Log.d(
                    TAG,
                    "[ZEGO-PUBLISH] Watch-Party ACTIVE: streamId=$streamId wantAudio=$wantAudio wantCam=$wantCam (audioPerm=$hasAudioPerm camPerm=$hasCamPerm)"
                )
            } else {
                engine.muteMicrophone(true)
                engine.mutePublishStreamAudio(true)
                engine.mutePublishStreamVideo(true)
                isMicMuted.set(true)
                engine.stopPreview()
                attachedLocalSurface = null
                isPreviewActive = false
                engine.enableCamera(false)
                isCameraOn.set(false)
                if (isPublishing.get()) {
                    engine.stopPublishingStream()
                    isPublishing.set(false)
                }
                Log.d(TAG, "[ZEGO-PUBLISH] Watch-Party STOPPED streamId=$streamId")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "[ZEGO-ERROR] syncWatchPartyPublishingOnMain failed: ${e.message}", e)
        }
    }

    /**
     * Join Watch Party room in Audience/Co-watch Mode (GENERAL audio mode so media playback + voice coexist cleanly)
     */
    fun joinWatchParty(
        context: Context,
        roomId: String,
        userId: String,
        userName: String,
        onConnected: (() -> Unit)? = null,
        isStealthMode: Boolean = false
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val safeRoomId = sanitizeId(roomId, "room")
        onCallConnected = onConnected
        RealVoipEngine.ensureWatchPartyAudioReady(appCtx, true)
        logPermissionDiagnostics("joinWatchParty($safeRoomId)", appCtx)

        val isNewRoomAtEntry = lastWatchPartyRoomInit != safeRoomId
        if (isNewRoomAtEntry || isStealthMode) {
            isWatchPartyAudioOn.set(false)
            isWatchPartyCameraOn.set(false)
            pendingMicUnmute = false
            isMicMuted.set(true)
            isCameraOn.set(false)
        }

        initEngine(appCtx, forWatchParty = true, forVideoCall = false) { success ->
            if (!success || zegoEngine == null) {
                Log.e(TAG, "[ZEGO-ERROR] joinWatchParty aborted: Zego init failed")
                return@initEngine
            }
            runOnMain {
                try {
                    val engine = zegoEngine ?: return@runOnMain
                    val safeUserId = if (isStealthMode) {
                        "stealth_${System.currentTimeMillis() % 1000000}"
                    } else {
                        val rawUid = if (userId.isBlank() || userId == "user_me") "u_${System.currentTimeMillis() % 100000}" else userId
                        sanitizeId(rawUid, "u")
                    }
                    val safeUserName = if (isStealthMode) "stealth" else userName.ifBlank { safeUserId }

                    switchOutOfCurrentRoomIfNeeded(engine, safeRoomId)

                    lastWatchPartyRoomInit = safeRoomId
                    isWatchPartyMode = true
                    isStealthSession = isStealthMode
                    currentSafeUserId = safeUserId
                    currentDisplayName = safeUserName
                    pendingPublishRoomId = safeRoomId
                    pendingPublishStreamId = buildStreamId(safeRoomId, safeUserId)

                    val alreadyJoiningOrJoined = currentRoomId == safeRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentRoomId = safeRoomId
                    isSpeakerOn.set(true)

                    ensureAudioDeviceModeWhenIdle(engine, ZegoAudioDeviceMode.GENERAL)
                    applyVoiceAudioSettings(engine, speaker = true)

                    if (!alreadyJoiningOrJoined) {
                        if (isStealthMode || (!isWatchPartyAudioOn.get() && !isWatchPartyCameraOn.get())) {
                            engine.muteMicrophone(true)
                            engine.mutePublishStreamAudio(true)
                            engine.enableCamera(false)
                            engine.mutePublishStreamVideo(true)
                        }

                        loginRetryCount = 0
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        val user = ZegoUser(safeUserId, safeUserName)
                        val roomConfig = ZegoRoomConfig().apply {
                            isUserStatusNotify = !isStealthMode
                        }
                        engine.loginRoom(safeRoomId, user, roomConfig)
                        Log.d(TAG, "[ZEGO-PUBLISH] joinWatchParty loginRoom($safeRoomId, uid=$safeUserId, stealth=$isStealthMode)")
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(engine)
                        onConnected?.invoke()
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] joinWatchParty error: ${e.message}", e)
                }
            }
        }
    }

    /**
     * Start publishing Walkie-Talkie microphone audio in a Watch-Party room
     */
    fun startPublishingAudio(context: Context? = null, roomId: String, userId: String) {
        val appCtx = context?.applicationContext ?: context ?: appContextRef
        if (appCtx != null) {
            appContextRef = appCtx
            RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        }

        if (!hasRecordAudioPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] startPublishingAudio blocked: RECORD_AUDIO not granted!")
            return
        }

        val safeRoomId = sanitizeId(roomId, "room")
        val rawUid = if (userId.isBlank() || userId == "user_me") currentSafeUserId.ifBlank { "u_${System.currentTimeMillis() % 100000}" } else userId
        val safeUserId = sanitizeId(rawUid, "u")
        val streamId = buildStreamId(safeRoomId, safeUserId)

        lastWatchPartyRoomInit = safeRoomId
        isWatchPartyMode = true
        isStealthSession = false
        isWatchPartyAudioOn.set(true)
        pendingMicUnmute = true
        isMicMuted.set(false)
        currentSafeUserId = safeUserId
        pendingPublishRoomId = safeRoomId
        pendingPublishStreamId = streamId

        val startBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: return@runOnMain
                    if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                    switchOutOfCurrentRoomIfNeeded(eg, safeRoomId)
                    ensureAudioDeviceModeWhenIdle(eg, ZegoAudioDeviceMode.GENERAL)

                    if (currentRoomId != safeRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = safeRoomId
                        currentDisplayName = currentDisplayName.ifBlank { safeUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        eg.loginRoom(
                            safeRoomId,
                            ZegoUser(safeUserId, currentDisplayName),
                            ZegoRoomConfig().apply { isUserStatusNotify = true }
                        )
                        Log.d(TAG, "[ZEGO-PUBLISH] startPublishingAudio triggered loginRoom($safeRoomId, uid=$safeUserId)")
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        Log.d(TAG, "[ZEGO-PUBLISH] startPublishingAudio queued while LOGGING_IN ($safeRoomId)")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] startPublishingAudio error: ${e.message}", e)
                }
            }
        }

        if ((zegoEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) && appCtx != null) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && zegoEngine != null && isWatchPartyAudioOn.get()) {
                    startBlock()
                }
            }
        } else {
            startBlock()
        }
    }

    fun startPublishingAudio(roomId: String, userId: String) {
        startPublishingAudio(null, roomId, userId)
    }

    /**
     * Stop publishing Walkie-Talkie microphone audio (keeps Room Camera alive if enabled)
     */
    fun stopPublishingAudio() {
        isWatchPartyAudioOn.set(false)
        pendingMicUnmute = false
        isMicMuted.set(true)
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                } else {
                    engine.muteMicrophone(true)
                    engine.mutePublishStreamAudio(true)
                    if (isPublishing.get()) {
                        engine.stopPublishingStream()
                        isPublishing.set(false)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] stopPublishingAudio error: ${e.message}")
            }
        }
    }

    /**
     * Start publishing live Camera video in a Watch-Party room
     */
    fun startWatchPartyCamera(
        context: Context,
        roomId: String,
        userId: String,
        isFront: Boolean = true
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        if (!hasCameraPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] startWatchPartyCamera blocked: CAMERA permission not granted!")
            return
        }

        val safeRoomId = sanitizeId(roomId, "room")
        val rawUid = if (userId.isBlank() || userId == "user_me") currentSafeUserId.ifBlank { "u_${System.currentTimeMillis() % 100000}" } else userId
        val safeUserId = sanitizeId(rawUid, "u")
        val streamId = buildStreamId(safeRoomId, safeUserId)

        lastWatchPartyRoomInit = safeRoomId
        isWatchPartyMode = true
        isStealthSession = false
        isFrontCamera.set(isFront)
        isWatchPartyCameraOn.set(true)
        isCameraOn.set(true)
        currentSafeUserId = safeUserId
        pendingPublishRoomId = safeRoomId
        pendingPublishStreamId = streamId

        val startCamBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: return@runOnMain
                    if (!hasCameraPermission(appContextRef)) return@runOnMain
                    switchOutOfCurrentRoomIfNeeded(eg, safeRoomId)
                    ensureAudioDeviceModeWhenIdle(eg, ZegoAudioDeviceMode.GENERAL)

                    if (currentRoomId != safeRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = safeRoomId
                        currentDisplayName = currentDisplayName.ifBlank { safeUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        eg.loginRoom(
                            safeRoomId,
                            ZegoUser(safeUserId, currentDisplayName),
                            ZegoRoomConfig().apply { isUserStatusNotify = true }
                        )
                        Log.d(TAG, "[ZEGO-PUBLISH] startWatchPartyCamera triggered loginRoom($safeRoomId, uid=$safeUserId)")
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        Log.d(TAG, "[ZEGO-PUBLISH] startWatchPartyCamera queued while LOGGING_IN ($safeRoomId)")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] startWatchPartyCamera error: ${e.message}", e)
                }
            }
        }

        if (zegoEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && zegoEngine != null && isWatchPartyCameraOn.get()) {
                    startCamBlock()
                }
            }
        } else {
            startCamBlock()
        }
    }

    /**
     * Stop publishing Room Camera video (keeps Walkie-Talkie mic alive if active)
     */
    fun stopWatchPartyCamera() {
        isWatchPartyCameraOn.set(false)
        isCameraOn.set(false)
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                engine.stopPreview()
                attachedLocalSurface = null
                isPreviewActive = false
                engine.enableCamera(false)
                engine.mutePublishStreamVideo(true)
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] stopWatchPartyCamera error: ${e.message}")
            }
        }
    }

    fun switchWatchPartyCamera(isFront: Boolean) {
        isFrontCamera.set(isFront)
        runOnMain {
            try {
                zegoEngine?.useFrontCamera(isFront)
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] switchWatchPartyCamera error: ${e.message}")
            }
        }
    }

    /**
     * Ensure 1-to-1 call publishing starts/resumes cleanly after runtime RECORD_AUDIO permission is granted
     */
    fun ensureAudioPublishingAfterPermission(context: Context, roomId: String, userId: String, muted: Boolean) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        if (!hasRecordAudioPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] ensureAudioPublishingAfterPermission skipped: RECORD_AUDIO not granted")
            return
        }
        RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        val safeRoomId = sanitizeId(roomId, "room")
        val rawUid = if (userId.isBlank() || userId == "user_me") currentSafeUserId.ifBlank { "u_${System.currentTimeMillis() % 100000}" } else userId
        val safeUserId = sanitizeId(rawUid, "u")
        val streamId = buildStreamId(safeRoomId, safeUserId)

        currentSafeUserId = safeUserId
        pendingPublishRoomId = safeRoomId
        pendingPublishStreamId = streamId
        pendingMicUnmute = !muted
        isMicMuted.set(muted)

        val resumeBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: return@runOnMain
                    if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                    if (currentRoomId != safeRoomId || roomLoginState == RoomLoginState.IDLE) {
                        ensureAudioDeviceModeWhenIdle(eg, preferredCallAudioDeviceMode())
                        currentRoomId = safeRoomId
                        loggedInRoomId = ""
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        eg.loginRoom(
                            safeRoomId,
                            ZegoUser(safeUserId, currentDisplayName.ifBlank { safeUserId }),
                            ZegoRoomConfig().apply { isUserStatusNotify = true }
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        applyVoiceAudioSettings(eg, isSpeakerOn.get())
                        eg.enableAudioCaptureDevice(true)
                        eg.setCaptureVolume(100)
                        eg.muteMicrophone(muted)
                        eg.mutePublishStreamAudio(muted)
                        if (isPublishing.get()) {
                            try { eg.stopPublishingStream() } catch (_: Throwable) {}
                        }
                        eg.startPublishingStream(streamId)
                        isPublishing.set(true)
                        Log.d(TAG, "[ZEGO-PUBLISH] Resumed 1-to-1 audio stream=$streamId after permission grant (muted=$muted)")
                    } else {
                        Log.d(TAG, "[ZEGO-PUBLISH] 1-to-1 permission grant queued while LOGGING_IN ($safeRoomId)")
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] ensureAudioPublishingAfterPermission error: ${e.message}", e)
                }
            }
        }

        if (zegoEngine == null) {
            initEngine(appCtx, forWatchParty = false, forVideoCall = isCurrentCallVideoMode) { ok ->
                if (ok && zegoEngine != null) resumeBlock()
            }
        } else {
            resumeBlock()
        }
    }

    /**
     * Start or join a 1-to-1 voice or video call session via Zego
     */
    fun startCall(
        context: Context,
        roomId: String,
        userId: String,
        userName: String,
        isVideo: Boolean,
        isOutgoing: Boolean,
        onConnected: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val safeRoomId = sanitizeId(roomId, "room")
        onCallConnected = onConnected

        isCurrentCallVideoMode = isVideo
        isRemoteVideoOn = false
        isRemoteVideoEnabledState = false
        attachedLocalSurface = null
        attachedRemoteSurface = null
        attachedRemoteStreamId = null
        isPreviewActive = false
        isSpeakerOn.set(isVideo)
        isCameraOn.set(isVideo)
        isWatchPartyMode = false
        isStealthSession = false
        isWatchPartyAudioOn.set(false)
        isWatchPartyCameraOn.set(false)

        logPermissionDiagnostics("startCall($safeRoomId, video=$isVideo)", appCtx)

        initEngine(appCtx, forWatchParty = false, forVideoCall = isVideo) { success ->
            if (!success || zegoEngine == null) {
                Log.e(TAG, "[ZEGO-ERROR] startCall failed: Zego init unsuccessful")
                onError?.invoke("تعذر الاتصال بخوادم Zego للمكالمات")
                return@initEngine
            }

            runOnMain {
                try {
                    val engine = zegoEngine ?: return@runOnMain
                    val nonEmptyUid = if (userId.isBlank() || userId == "user_me") {
                        "guest_${System.currentTimeMillis() % 1000000}"
                    } else userId
                    val safeUserId = sanitizeId(nonEmptyUid, "u")
                    val safeUserName = userName.ifBlank { safeUserId }

                    switchOutOfCurrentRoomIfNeeded(engine, safeRoomId)

                    val alreadyInOrJoining = currentRoomId == safeRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentSafeUserId = safeUserId
                    currentDisplayName = safeUserName
                    currentRoomId = safeRoomId

                    val hasAudioPerm = hasRecordAudioPermission(appCtx)
                    val hasCameraPerm = hasCameraPermission(appCtx)

                    ensureAudioDeviceModeWhenIdle(engine, preferredCallAudioDeviceMode())
                    applyVoiceAudioSettings(engine, isSpeakerOn.get())

                    val streamId = buildStreamId(safeRoomId, safeUserId)
                    pendingPublishRoomId = safeRoomId
                    pendingPublishStreamId = streamId
                    pendingMicUnmute = hasAudioPerm

                    try {
                        if (hasAudioPerm) {
                            engine.enableAudioCaptureDevice(true)
                            engine.setCaptureVolume(100)
                            engine.muteMicrophone(false)
                            engine.mutePublishStreamAudio(false)
                            isMicMuted.set(false)
                        } else {
                            engine.muteMicrophone(true)
                            engine.mutePublishStreamAudio(true)
                            isMicMuted.set(true)
                        }

                        val enableCam = isVideo && hasCameraPerm
                        engine.useFrontCamera(isFrontCamera.get())
                        engine.enableCamera(enableCam)
                        engine.mutePublishStreamVideo(!enableCam)
                        isCameraOn.set(enableCam)
                        if (enableCam) {
                            localVideoView?.let { tv ->
                                bindLocalPreviewSafe(engine, tv, isWatchParty = false)
                            }
                        } else {
                            isPreviewActive = false
                            attachedLocalSurface = null
                            engine.stopPreview()
                        }
                    } catch (_: Throwable) {}

                    if (!alreadyInOrJoining) {
                        loginRetryCount = 0
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        val user = ZegoUser(safeUserId, safeUserName)
                        val roomConfig = ZegoRoomConfig().apply {
                            isUserStatusNotify = true
                        }
                        engine.loginRoom(safeRoomId, user, roomConfig)
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && hasAudioPerm) {
                        try {
                            engine.enableAudioCaptureDevice(true)
                            engine.setCaptureVolume(100)
                            engine.muteMicrophone(false)
                            engine.mutePublishStreamAudio(false)
                            engine.mutePublishStreamVideo(!(isVideo && hasCameraPerm))
                            if (!isPublishing.get()) {
                                engine.startPublishingStream(streamId)
                                isPublishing.set(true)
                            }
                            onConnected?.invoke()
                        } catch (pe: Throwable) {
                            Log.e(TAG, "[ZEGO-ERROR] startPublishingStream warning: ${pe.message}")
                        }
                    }

                    Log.d(
                        TAG,
                        "[ZEGO-PUBLISH] 1-to-1 call initiated: safeRoom=$safeRoomId uid=$safeUserId audioPerm=$hasAudioPerm camPerm=$hasCameraPerm isVideo=$isVideo outgoing=$isOutgoing"
                    )
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] Failed to start Zego room session: ${e.message}", e)
                    onError?.invoke(e.message ?: "خطأ في بدء جلسة Zego")
                }
            }
        }
    }

    /**
     * Mute / Unmute microphone
     */
    fun setMicrophoneMute(muted: Boolean) {
        isMicMuted.set(muted)
        pendingMicUnmute = !muted
        if (isWatchPartyMode) {
            isWatchPartyAudioOn.set(!muted)
        }
        runOnMain {
            try {
                zegoEngine?.let { engine ->
                    if (!muted && hasRecordAudioPermission(appContextRef)) {
                        engine.enableAudioCaptureDevice(true)
                        engine.setCaptureVolume(100)
                    }
                    engine.muteMicrophone(muted)
                    engine.mutePublishStreamAudio(muted)
                    val sId = pendingPublishStreamId
                    if (!muted && !isWatchPartyMode && !isPublishing.get() && loggedInRoomId == currentRoomId && sId != null && hasRecordAudioPermission(appContextRef)) {
                        engine.startPublishingStream(sId)
                        isPublishing.set(true)
                    }
                    Log.d(TAG, "[ZEGO-PUBLISH] setMicrophoneMute($muted) streamId=$sId publishing=${isPublishing.get()}")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setMicrophoneMute error: ${e.message}")
            }
        }
    }

    /**
     * Enable / Disable speakerphone (synced with Android AudioManager)
     */
    fun setSpeakerEnabled(context: Context, enabled: Boolean) {
        isSpeakerOn.set(enabled)
        try {
            val am = (context.applicationContext ?: context).getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = enabled
                am.isMicrophoneMute = false
            }
        } catch (_: Throwable) {}
        runOnMain {
            try {
                zegoEngine?.let { engine ->
                    engine.muteSpeaker(false)
                    engine.muteAllPlayStreamAudio(false)
                    engine.setAudioRouteToSpeaker(enabled)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setSpeakerEnabled error: ${e.message}")
            }
        }
    }

    /**
     * Enable / Disable camera (1-to-1 calls)
     */
    fun setCameraEnabled(enabled: Boolean) {
        isCameraOn.set(enabled)
        if (isWatchPartyMode) {
            isWatchPartyCameraOn.set(enabled)
        }
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                } else {
                    if (enabled && hasCameraPermission(appContextRef)) {
                        engine.useFrontCamera(isFrontCamera.get())
                        engine.enableCamera(true)
                        engine.mutePublishStreamVideo(false)
                        if (hasRecordAudioPermission(appContextRef)) {
                            engine.enableAudioCaptureDevice(true)
                            engine.muteMicrophone(isMicMuted.get())
                            engine.mutePublishStreamAudio(isMicMuted.get())
                            engine.setCaptureVolume(100)
                        }
                        localVideoView?.let { tv ->
                            bindLocalPreviewSafe(engine, tv, isWatchParty = false)
                        }
                        val sId = pendingPublishStreamId
                        if (!isPublishing.get() && loggedInRoomId == currentRoomId && sId != null) {
                            engine.startPublishingStream(sId)
                            isPublishing.set(true)
                        }
                        Log.d(TAG, "[ZEGO-PUBLISH] 1-to-1 Camera ENABLED stream=$sId")
                    } else {
                        isPreviewActive = false
                        attachedLocalSurface = null
                        engine.stopPreview()
                        engine.enableCamera(false)
                        engine.mutePublishStreamVideo(true)
                        Log.d(TAG, "[ZEGO-PUBLISH] 1-to-1 Camera DISABLED (hasPerm=${hasCameraPermission(appContextRef)})")
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "[ZEGO-ERROR] setCameraEnabled error: ${e.message}", e)
            }
        }
    }

    /**
     * Switch front / back camera
     */
    fun switchCamera() {
        val next = !isFrontCamera.get()
        isFrontCamera.set(next)
        runOnMain {
            try {
                zegoEngine?.useFrontCamera(next)
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] switchCamera error: ${e.message}")
            }
        }
    }

    fun setAudioProcessingOptions(ans: Boolean, aec: Boolean, agc: Boolean) {
        ansEnabled.set(ans)
        aecEnabled.set(aec)
        agcEnabled.set(agc)
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                engine.enableANS(ans)
                engine.enableAEC(aec)
                engine.enableAGC(agc)
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setAudioProcessingOptions error: ${e.message}")
            }
        }
    }

    fun setRemoteUserAudioMuted(userId: String, muted: Boolean) {
        val cleanKey = normalizeKey(sanitizeId(userId, "u"))
        val rawKey = normalizeKey(userId)
        if (muted) {
            if (cleanKey.isNotEmpty()) mutedRemoteUsers.add(cleanKey)
            if (rawKey.isNotEmpty()) mutedRemoteUsers.add(rawKey)
        } else {
            mutedRemoteUsers.remove(cleanKey)
            mutedRemoteUsers.remove(rawKey)
        }
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                val streamId = findRemoteStreamIdForUser(userId)
                    ?: if (currentRoomId.isNotEmpty() && cleanKey.isNotEmpty()) buildStreamId(currentRoomId, cleanKey) else null
                if (streamId != null) {
                    engine.mutePlayStreamAudio(streamId, muted)
                    engine.setPlayVolume(streamId, if (muted) 0 else 100)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setRemoteUserAudioMuted error: ${e.message}")
            }
        }
    }

    /**
     * Leave call / Watch-Party and clean up all room session resources (Idempotent & non-blocking)
     */
    fun endCall(context: Context? = null, roomId: String = currentRoomId) {
        onCallConnected = null
        onCallDisconnected = null
        onRemoteUserJoined = null
        onRemoteUserLeft = null
        onRemoteStreamActiveChanged = null
        onRemoteVideoEnabledChanged = null
        onRemoteCameraStreamChanged = null

        val resolvedParamRoom = if (roomId.isNotEmpty()) sanitizeId(roomId, "room") else ""
        val targetRoom = when {
            currentRoomId.isNotEmpty() -> currentRoomId
            loggedInRoomId.isNotEmpty() -> loggedInRoomId
            else -> resolvedParamRoom
        }
        val wasPublishing = isPublishing.getAndSet(false)
        val prevRemoteStreams = remoteUserStreams.values.distinct().toList()
        val prevActiveRemote = activeRemoteStreamId

        isIntentionalLogout = true
        pendingMicUnmute = false
        pendingPublishStreamId = null
        pendingPublishRoomId = null
        isWatchPartyAudioOn.set(false)
        isWatchPartyCameraOn.set(false)
        isWatchPartyMode = false
        lastWatchPartyRoomInit = ""
        isStealthSession = false
        isCurrentCallVideoMode = false
        isRemoteVideoOn = false
        isRemoteVideoEnabledState = false
        isPreviewActive = false
        isMicMuted.set(false)
        isCameraOn.set(false)
        isSpeakerOn.set(false)
        activeRemoteStreamId = null
        attachedLocalSurface = null
        attachedRemoteSurface = null
        attachedRemoteStreamId = null
        remoteUserStreams.clear()
        remoteStreamToUser.clear()
        mutedRemoteUsers.clear()
        watchPartyRemoteViews.clear()
        watchPartyBoundStreams.clear()
        playingStreamHasCanvas.clear()
        playingStreamViewIds.clear()
        activePlayingStreams.clear()
        remoteCameraOpenKeys.clear()
        remoteVideoReadyKeys.clear()
        remoteVideoReadyStreams.clear()
        watchPartyLocalView = null
        localVideoView = null
        remoteVideoView = null
        currentRoomId = ""
        loggedInRoomId = ""
        currentSafeUserId = ""
        currentDisplayName = ""
        roomLoginState = RoomLoginState.IDLE
        loginRetryCount = 0
        bumpWatchPartyRevision()

        if (targetRoom.isEmpty() && !wasPublishing && prevActiveRemote == null && prevRemoteStreams.isEmpty()) {
            return
        }

        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (wasPublishing) {
                    try { engine.stopPublishingStream() } catch (_: Throwable) {}
                }
                prevRemoteStreams.forEach { sId ->
                    try { engine.stopPlayingStream(sId) } catch (_: Throwable) {}
                }
                if (prevActiveRemote != null && !prevRemoteStreams.contains(prevActiveRemote)) {
                    try { engine.stopPlayingStream(prevActiveRemote) } catch (_: Throwable) {}
                }
                try { engine.stopPreview() } catch (_: Throwable) {}
                try { engine.enableCamera(false) } catch (_: Throwable) {}
                try { engine.muteMicrophone(true) } catch (_: Throwable) {}
                if (targetRoom.isNotEmpty()) {
                    try { engine.logoutRoom(targetRoom) } catch (_: Throwable) {}
                }
                Log.d(TAG, "[ZEGO-PUBLISH] endCall cleaned up room=$targetRoom")
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] Error leaving Zego room: ${e.message}")
            }
        }
    }
}
