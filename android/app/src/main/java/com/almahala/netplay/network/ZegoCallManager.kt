package com.almahala.netplay.network

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.TextureView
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

    // 1-to-1 video views & bound caches (prevents 1-second Compose update resets)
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

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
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
                k == cleanKey || k == rawKey || v.endsWith("_$cleanKey", ignoreCase = true)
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

    private fun preferredCallAudioDeviceMode(): ZegoAudioDeviceMode {
        return try {
            ZegoAudioDeviceMode.COMMUNICATION3
        } catch (_: Throwable) {
            ZegoAudioDeviceMode.COMMUNICATION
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
                Log.d(TAG, "AudioDeviceMode set to $targetMode")
            } catch (e: Throwable) {
                Log.w(TAG, "setAudioDeviceMode warning ($targetMode): ${e.message}")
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
    }

    private fun buildCanvas(view: TextureView): ZegoCanvas {
        return ZegoCanvas(view).apply {
            viewMode = ZegoViewMode.ASPECT_FILL
        }
    }

    private fun playRemoteStreamSafe(engine: ZegoExpressEngine, streamId: String, remoteUserId: String, forceRebind: Boolean = false) {
        val rawKey = normalizeKey(remoteUserId)
        val cleanKey = normalizeKey(sanitizeId(remoteUserId, "u"))
        val isUserMuted = mutedRemoteUsers.contains(cleanKey) || mutedRemoteUsers.contains(rawKey)
        try {
            val view = if (isWatchPartyMode) {
                watchPartyRemoteViews[cleanKey] ?: watchPartyRemoteViews[rawKey]
            } else {
                remoteVideoView
            }
            if (!isWatchPartyMode) {
                if (!forceRebind && view != null && attachedRemoteSurface === view && attachedRemoteStreamId == streamId) {
                    engine.muteSpeaker(false)
                    engine.muteAllPlayStreamAudio(false)
                    engine.mutePlayStreamAudio(streamId, isUserMuted)
                    engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
                    return
                }
                if (view != null) {
                    engine.startPlayingStream(streamId, buildCanvas(view))
                    attachedRemoteSurface = view
                    attachedRemoteStreamId = streamId
                } else {
                    engine.startPlayingStream(streamId)
                    attachedRemoteSurface = null
                    attachedRemoteStreamId = streamId
                }
            } else {
                if (view != null) {
                    engine.startPlayingStream(streamId, buildCanvas(view))
                } else {
                    engine.startPlayingStream(streamId)
                }
            }
            engine.muteSpeaker(false)
            engine.muteAllPlayStreamAudio(false)
            engine.muteAllPlayStreamVideo(false)
            engine.mutePlayStreamAudio(streamId, isUserMuted)
            engine.mutePlayStreamVideo(streamId, false)
            engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
            engine.setAudioRouteToSpeaker(isSpeakerOn.get())
        } catch (e: Throwable) {
            Log.w(TAG, "playRemoteStreamSafe warning ($streamId): ${e.message}")
        }
    }

    fun attachLocalVideoView(view: TextureView?) {
        localVideoView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view != null && isCameraOn.get() && hasCameraPermission(appContextRef)) {
                    if (attachedLocalSurface === view && isPreviewActive) {
                        return@runOnMain
                    }
                    engine.useFrontCamera(isFrontCamera.get())
                    engine.enableCamera(true)
                    engine.startPreview(buildCanvas(view))
                    attachedLocalSurface = view
                    isPreviewActive = true
                } else if (view == null && !isCameraOn.get() && !isWatchPartyCameraOn.get()) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.stopPreview()
                } else if (view == null) {
                    attachedLocalSurface = null
                }
            } catch (e: Throwable) {
                Log.w(TAG, "attachLocalVideoView warning: ${e.message}")
            }
        }
    }

    fun attachRemoteVideoView(view: TextureView?) {
        remoteVideoView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                val streamId = activeRemoteStreamId ?: run {
                    if (view == null) {
                        attachedRemoteSurface = null
                        attachedRemoteStreamId = null
                    }
                    return@runOnMain
                }
                if (view != null) {
                    if (attachedRemoteSurface === view && attachedRemoteStreamId == streamId) {
                        return@runOnMain
                    }
                    engine.startPlayingStream(streamId, buildCanvas(view))
                    attachedRemoteSurface = view
                    attachedRemoteStreamId = streamId
                } else {
                    if (attachedRemoteSurface == null && attachedRemoteStreamId == streamId) {
                        return@runOnMain
                    }
                    engine.startPlayingStream(streamId)
                    attachedRemoteSurface = null
                    attachedRemoteStreamId = streamId
                }
                engine.muteSpeaker(false)
                engine.muteAllPlayStreamAudio(false)
                engine.mutePlayStreamAudio(streamId, false)
                engine.setPlayVolume(streamId, 100)
                engine.setAudioRouteToSpeaker(isSpeakerOn.get())
            } catch (e: Throwable) {
                Log.w(TAG, "attachRemoteVideoView warning: ${e.message}")
            }
        }
    }

    private val watchPartyBoundStreams = ConcurrentHashMap<String, Pair<String, TextureView?>>()

    fun attachWatchPartyLocalView(view: TextureView?) {
        watchPartyLocalView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view != null && isWatchPartyCameraOn.get() && hasCameraPermission(appContextRef)) {
                    if (attachedLocalSurface === view && isPreviewActive) {
                        return@runOnMain
                    }
                    engine.useFrontCamera(isFrontCamera.get())
                    engine.enableCamera(true)
                    engine.startPreview(buildCanvas(view))
                    attachedLocalSurface = view
                    isPreviewActive = true
                } else if (view == null && !isWatchPartyCameraOn.get() && !isCameraOn.get()) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.stopPreview()
                } else if (view == null) {
                    attachedLocalSurface = null
                }
            } catch (e: Throwable) {
                Log.w(TAG, "attachWatchPartyLocalView warning: ${e.message}")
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
                val streamId = findRemoteStreamIdForUser(userId) ?: return@runOnMain
                val existing = watchPartyBoundStreams[cleanKey]
                if (existing != null && existing.first == streamId && existing.second === view) {
                    return@runOnMain
                }
                val isUserMuted = mutedRemoteUsers.contains(cleanKey) || mutedRemoteUsers.contains(rawKey)
                if (view != null) {
                    engine.startPlayingStream(streamId, buildCanvas(view))
                } else {
                    // Keep audio playing continuously when CAMERAS tab unmounts TextureView
                    engine.startPlayingStream(streamId)
                }
                watchPartyBoundStreams[cleanKey] = Pair(streamId, view)
                engine.muteSpeaker(false)
                engine.muteAllPlayStreamAudio(false)
                engine.mutePlayStreamAudio(streamId, isUserMuted)
                engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
            } catch (e: Throwable) {
                Log.w(TAG, "attachWatchPartyRemoteView warning ($userId): ${e.message}")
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
     * Initialize Zego Express Engine synchronously using cached/built-in credentials
     * so 1-to-1 calls & rooms never stall waiting for an HTTP round-trip.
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

        // Refresh config asynchronously for next launch without blocking current session
        try {
            CloudflareClient.getZegoConfig(appCtx) { ok, srvId, srvSign ->
                if (ok && srvId > 0L && srvSign.isNotBlank()) {
                    prefs.edit().putLong("app_id", srvId).putString("app_sign", srvSign).apply()
                }
            }
        } catch (_: Throwable) {}

        runOnMain {
            try {
                val mustRecreateNow = zegoEngine != null &&
                    initializedForWatchParty != null &&
                    initializedForWatchParty != forWatchParty &&
                    loggedInRoomId.isEmpty() &&
                    !isPublishing.get() &&
                    remoteUserStreams.isEmpty()

                if (mustRecreateNow) {
                    try {
                        ZegoExpressEngine.destroyEngine(null)
                    } catch (_: Throwable) {}
                    zegoEngine = null
                    isInitialized.set(false)
                    currentAudioDeviceMode = null
                }

                if (isInitialized.get() && zegoEngine != null) {
                    dispatchInitCallbacks(true)
                    return@runOnMain
                }
                val app = (appCtx as? Application) ?: (context as? Application)
                if (app == null) {
                    Log.w(TAG, "Application context unavailable for Zego init")
                    isInitialized.set(false)
                    dispatchInitCallbacks(false)
                    return@runOnMain
                }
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

                val created = ZegoExpressEngine.createEngine(profile, object : IZegoEventHandler() {
                    override fun onRoomStateChanged(
                        roomID: String?,
                        reason: ZegoRoomStateChangedReason?,
                        errorCode: Int,
                        extendedData: JSONObject?
                    ) {
                        Log.d(TAG, "Zego room state changed: room=$roomID, reason=$reason, code=$errorCode")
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
                                                            engine.startPreview(buildCanvas(tv))
                                                            attachedLocalSurface = tv
                                                            isPreviewActive = true
                                                        }
                                                    } else {
                                                        engine.enableCamera(false)
                                                        engine.mutePublishStreamVideo(true)
                                                        isPreviewActive = false
                                                    }
                                                    if ((hasAudio || canPublishCam) && !isPublishing.get()) {
                                                        engine.startPublishingStream(streamToPublish)
                                                        isPublishing.set(true)
                                                    }
                                                } catch (pe: Throwable) {
                                                    Log.w(TAG, "Deferred stream publish warning: ${pe.message}")
                                                }
                                            }
                                        }
                                        // Re-bind any remote streams that arrived slightly before LOGINED settled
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
                                    Log.w(TAG, "Zego room login error=$errorCode reason=$reason retry=$loginRetryCount")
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
                                                } catch (_: Throwable) {
                                                    roomLoginState = RoomLoginState.IDLE
                                                }
                                            }
                                        }, 900L * loginRetryCount)
                                    }
                                }
                            } catch (_: Throwable) {}
                        }
                    }

                    override fun onPublisherStateUpdate(
                        streamID: String?,
                        state: ZegoPublisherState?,
                        errorCode: Int,
                        extendedData: JSONObject?
                    ) {
                        Log.d(TAG, "Publisher state: stream=$streamID state=$state err=$errorCode")
                        if (errorCode != 0 && streamID != null && streamID == pendingPublishStreamId && currentRoomId.isNotEmpty()) {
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
                                            eg.setCaptureVolume(100)
                                            eg.startPublishingStream(streamID)
                                            isPublishing.set(true)
                                        }
                                    } catch (_: Throwable) {}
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
                        Log.d(TAG, "Player state: stream=$streamID state=$state err=$errorCode")
                        if (errorCode == 0 && state == ZegoPlayerState.PLAYING && streamID != null) {
                            runOnMain {
                                try {
                                    val eg = zegoEngine ?: return@runOnMain
                                    val uid = remoteStreamToUser[streamID].orEmpty()
                                    val isUserMuted = uid.isNotEmpty() && mutedRemoteUsers.contains(uid)
                                    eg.muteSpeaker(false)
                                    eg.muteAllPlayStreamAudio(false)
                                    eg.mutePlayStreamAudio(streamID, isUserMuted)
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
                                        playRemoteStreamSafe(eg, streamID, uid)
                                    }
                                }, 900L)
                            }
                        }
                    }

                    override fun onRemoteCameraStateUpdate(streamID: String?, state: ZegoRemoteDeviceState?) {
                        if (streamID.isNullOrBlank() || streamID == pendingPublishStreamId) return
                        val camOpen = state == ZegoRemoteDeviceState.OPEN
                        Log.d(TAG, "Remote camera state: stream=$streamID state=$state camOpen=$camOpen")
                        runOnMain {
                            if (!isWatchPartyMode) {
                                isRemoteVideoOn = camOpen
                                try { onRemoteVideoEnabledChanged?.invoke(camOpen) } catch (_: Throwable) {}
                                if (camOpen) {
                                    val uid = remoteStreamToUser[streamID].orEmpty()
                                    zegoEngine?.let { eg ->
                                        eg.muteAllPlayStreamVideo(false)
                                        eg.mutePlayStreamVideo(streamID, false)
                                        playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                                    }
                                }
                            }
                            val uid = remoteStreamToUser[streamID]
                            if (!uid.isNullOrBlank()) {
                                try { onRemoteCameraStreamChanged?.invoke(uid, camOpen) } catch (_: Throwable) {}
                            }
                        }
                    }

                    override fun onPlayerVideoSizeChanged(streamID: String?, width: Int, height: Int) {
                        if (streamID.isNullOrBlank() || streamID == pendingPublishStreamId) return
                        val hasVideoFrames = width > 0 && height > 0
                        runOnMain {
                            if (!isWatchPartyMode && hasVideoFrames) {
                                if (!isRemoteVideoOn) {
                                    isRemoteVideoOn = true
                                    try { onRemoteVideoEnabledChanged?.invoke(true) } catch (_: Throwable) {}
                                }
                                if (remoteVideoView != null && attachedRemoteSurface !== remoteVideoView) {
                                    val uid = remoteStreamToUser[streamID].orEmpty()
                                    zegoEngine?.let { eg ->
                                        playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                                    }
                                }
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
                                val uidKey = normalizeKey(remoteUserId)
                                if (updateType == ZegoUpdateType.ADD) {
                                    Log.d(TAG, "Remote Zego stream added: $streamId from $remoteUserId")
                                    activeRemoteStreamId = streamId
                                    remoteUserStreams[uidKey] = streamId
                                    remoteStreamToUser[streamId] = uidKey
                                    zegoEngine?.let { eg ->
                                        playRemoteStreamSafe(eg, streamId, remoteUserId, forceRebind = true)
                                    }
                                    if (!isWatchPartyMode && isCurrentCallVideoMode) {
                                        isRemoteVideoOn = true
                                        try { onRemoteVideoEnabledChanged?.invoke(true) } catch (_: Throwable) {}
                                    }
                                    try { onRemoteStreamActiveChanged?.invoke(true) } catch (_: Throwable) {}
                                    try { onRemoteCameraStreamChanged?.invoke(remoteUserId, true) } catch (_: Throwable) {}
                                    try { onRemoteUserJoined?.invoke(remoteUserId) } catch (_: Throwable) {}
                                } else if (updateType == ZegoUpdateType.DELETE) {
                                    Log.d(TAG, "Remote Zego stream removed: $streamId")
                                    remoteUserStreams.remove(uidKey)
                                    remoteStreamToUser.remove(streamId)
                                    if (attachedRemoteStreamId == streamId) {
                                        attachedRemoteStreamId = null
                                        attachedRemoteSurface = null
                                    }
                                    if (activeRemoteStreamId == streamId) {
                                        activeRemoteStreamId = remoteUserStreams.values.firstOrNull()
                                    }
                                    if (activeRemoteStreamId == null) {
                                        isRemoteVideoOn = false
                                        try { onRemoteVideoEnabledChanged?.invoke(false) } catch (_: Throwable) {}
                                    }
                                    try { zegoEngine?.stopPlayingStream(streamId) } catch (_: Throwable) {}
                                    try { onRemoteStreamActiveChanged?.invoke(activeRemoteStreamId != null) } catch (_: Throwable) {}
                                    try { onRemoteCameraStreamChanged?.invoke(remoteUserId, false) } catch (_: Throwable) {}
                                    try { onRemoteUserLeft?.invoke(remoteUserId) } catch (_: Throwable) {}
                                }
                            }
                        }
                    }
                })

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
                Log.d(TAG, "ZegoExpressEngine initialized=${isInitialized.get()} appId=$finalAppId watchParty=$forWatchParty scenario=$targetScenario")
                dispatchInitCallbacks(isInitialized.get())
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize Zego engine: ${e.message}", e)
                isInitialized.set(false)
                dispatchInitCallbacks(false)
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
                remoteUserStreams.values.toList().forEach { sId ->
                    try { engine.stopPlayingStream(sId) } catch (_: Throwable) {}
                }
                engine.stopPreview()
                engine.enableCamera(false)
                engine.muteMicrophone(true)
                engine.logoutRoom(roomToLeave)
            } catch (_: Throwable) {}
            remoteUserStreams.clear()
            remoteStreamToUser.clear()
            activeRemoteStreamId = null
            loggedInRoomId = ""
            currentRoomId = ""
            roomLoginState = RoomLoginState.IDLE
        }
    }

    private fun syncWatchPartyPublishingOnMain(engine: ZegoExpressEngine) {
        if (!isWatchPartyMode || isStealthSession) return
        if (loggedInRoomId.isEmpty() || loggedInRoomId != currentRoomId) return

        val hasAudioPerm = hasRecordAudioPermission(appContextRef)
        val wantAudio = isWatchPartyAudioOn.get() && hasAudioPerm
        val wantCam = isWatchPartyCameraOn.get() && hasCameraPermission(appContextRef)

        val streamId = pendingPublishStreamId ?: buildStreamId(currentRoomId, currentSafeUserId)
        pendingPublishRoomId = currentRoomId
        pendingPublishStreamId = streamId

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
                    watchPartyLocalView?.let { engine.startPreview(buildCanvas(it)) }
                } else {
                    engine.stopPreview()
                    engine.enableCamera(false)
                    engine.mutePublishStreamVideo(true)
                    isCameraOn.set(false)
                }

                if (!isPublishing.get()) {
                    engine.startPublishingStream(streamId)
                    isPublishing.set(true)
                }
            } else {
                engine.muteMicrophone(true)
                engine.mutePublishStreamAudio(true)
                engine.mutePublishStreamVideo(true)
                isMicMuted.set(true)
                engine.stopPreview()
                engine.enableCamera(false)
                isCameraOn.set(false)
                if (isPublishing.get()) {
                    engine.stopPublishingStream()
                    isPublishing.set(false)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "syncWatchPartyPublishingOnMain warning: ${e.message}")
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
        RealVoipEngine.ensureWatchPartyAudioReady(appCtx)

        initEngine(appCtx, forWatchParty = true, forVideoCall = false) { success ->
            if (!success || zegoEngine == null) return@initEngine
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

                    val isNewWatchPartyRoom = lastWatchPartyRoomInit != safeRoomId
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
                        if (isNewWatchPartyRoom || isStealthMode) {
                            isWatchPartyAudioOn.set(false)
                            isWatchPartyCameraOn.set(false)
                            pendingMicUnmute = false
                            isMicMuted.set(true)
                            isCameraOn.set(false)
                        }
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
                        Log.d(TAG, "Zego watch party joining: safeRoomId=$safeRoomId stealth=$isStealthMode")
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(engine)
                        onConnected?.invoke()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "joinWatchParty non-fatal warning: ${e.message}")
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
            RealVoipEngine.ensureWatchPartyAudioReady(appCtx)
        }

        if (!hasRecordAudioPermission(appCtx)) {
            Log.w(TAG, "startPublishingAudio skipped: RECORD_AUDIO not granted")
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
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(eg)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "startPublishingAudio error: ${e.message}")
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
                Log.w(TAG, "stopPublishingAudio error: ${e.message}")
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
        RealVoipEngine.ensureWatchPartyAudioReady(appCtx)
        if (!hasCameraPermission(appCtx)) {
            Log.w(TAG, "startWatchPartyCamera skipped: CAMERA permission not granted")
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
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(eg)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "startWatchPartyCamera error: ${e.message}")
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
                engine.enableCamera(false)
                engine.mutePublishStreamVideo(true)
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "stopWatchPartyCamera error: ${e.message}")
            }
        }
    }

    fun switchWatchPartyCamera(isFront: Boolean) {
        isFrontCamera.set(isFront)
        runOnMain {
            try {
                zegoEngine?.useFrontCamera(isFront)
            } catch (e: Throwable) {
                Log.w(TAG, "switchWatchPartyCamera error: ${e.message}")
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
            Log.w(TAG, "ensureAudioPublishingAfterPermission skipped: RECORD_AUDIO not granted")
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
                            // Restart stream cleanly if previously started without mic permission
                            try { eg.stopPublishingStream() } catch (_: Throwable) {}
                        }
                        eg.startPublishingStream(streamId)
                        isPublishing.set(true)
                    }
                } catch (_: Throwable) {}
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

        initEngine(appCtx, forWatchParty = false, forVideoCall = isVideo) { success ->
            if (!success || zegoEngine == null) {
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
                                engine.startPreview(buildCanvas(tv))
                                attachedLocalSurface = tv
                                isPreviewActive = true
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
                            Log.w(TAG, "startPublishingStream non-fatal warning: ${pe.message}")
                        }
                    }

                    Log.d(TAG, "Zego call initiated: safeRoomId=$safeRoomId, uid=$safeUserId, hasAudio=$hasAudioPerm, hasCam=$hasCameraPerm, isVideo=$isVideo, isOutgoing=$isOutgoing")
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to start Zego room session: ${e.message}", e)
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
                }
            } catch (e: Throwable) {
                Log.w(TAG, "setMicrophoneMute error: ${e.message}")
            }
        }
    }

    /**
     * Enable / Disable speakerphone
     */
    fun setSpeakerEnabled(context: Context, enabled: Boolean) {
        isSpeakerOn.set(enabled)
        runOnMain {
            try {
                zegoEngine?.let { engine ->
                    engine.muteSpeaker(false)
                    engine.muteAllPlayStreamAudio(false)
                    engine.setAudioRouteToSpeaker(enabled)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "setSpeakerEnabled error: ${e.message}")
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
                            engine.startPreview(buildCanvas(tv))
                            attachedLocalSurface = tv
                            isPreviewActive = true
                        }
                        val sId = pendingPublishStreamId
                        if (!isPublishing.get() && loggedInRoomId == currentRoomId && sId != null) {
                            engine.startPublishingStream(sId)
                            isPublishing.set(true)
                        }
                    } else {
                        isPreviewActive = false
                        attachedLocalSurface = null
                        engine.stopPreview()
                        engine.enableCamera(false)
                        engine.mutePublishStreamVideo(true)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "setCameraEnabled error: ${e.message}")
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
                Log.w(TAG, "switchCamera error: ${e.message}")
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
                Log.w(TAG, "setAudioProcessingOptions error: ${e.message}")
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
                Log.w(TAG, "setRemoteUserAudioMuted error: ${e.message}")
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
        val prevRemoteStreams = remoteUserStreams.values.toList()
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
        watchPartyLocalView = null
        localVideoView = null
        remoteVideoView = null
        currentRoomId = ""
        loggedInRoomId = ""
        currentSafeUserId = ""
        currentDisplayName = ""
        roomLoginState = RoomLoginState.IDLE
        loginRetryCount = 0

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
            } catch (e: Throwable) {
                Log.w(TAG, "Error leaving Zego room: ${e.message}")
            }
        }
    }
}
