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
import im.zego.zegoexpress.constants.ZegoRoomStateChangedReason
import im.zego.zegoexpress.constants.ZegoScenario
import im.zego.zegoexpress.constants.ZegoUpdateType
import im.zego.zegoexpress.entity.ZegoCanvas
import im.zego.zegoexpress.entity.ZegoEngineProfile
import im.zego.zegoexpress.entity.ZegoRoomConfig
import im.zego.zegoexpress.entity.ZegoStream
import im.zego.zegoexpress.entity.ZegoUser
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * ZegoCallManager: Official Voice & Video Calling Engine for Al-Mahalla.
 * Handles Zego Cloud initialization, room login, audio/video streaming,
 * microphone mute/unmute, speaker switching, camera controls, and clean call lifecycle.
 */
object ZegoCallManager {
    private const val TAG = "ZegoCallManager"
    private const val DEFAULT_APP_ID = 1477087305L
    private const val DEFAULT_APP_SIGN = "29c005b621138958b88eea14c91bd62b2189095171ce962ffe3680974493b41d"

    private var zegoEngine: ZegoExpressEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isInitialized = AtomicBoolean(false)
    private val isInitializing = AtomicBoolean(false)
    private val initLock = Any()
    private val pendingInitCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var currentRoomId: String = ""
    private var loggedInRoomId: String = ""
    private var currentSafeUserId: String = ""
    private var pendingPublishRoomId: String? = null
    private var pendingPublishStreamId: String? = null
    private var pendingMicUnmute: Boolean = false
    private val isPublishing = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isSpeakerOn = AtomicBoolean(false)
    private val isCameraOn = AtomicBoolean(false)
    private val isFrontCamera = AtomicBoolean(true)
    private var appContextRef: Context? = null
    @Volatile
    private var localVideoView: TextureView? = null
    @Volatile
    private var remoteVideoView: TextureView? = null
    @Volatile
    private var activeRemoteStreamId: String? = null
    private val remoteUserStreams = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val mutedRemoteUsers = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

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

    fun isRemoteStreamActive(): Boolean = activeRemoteStreamId != null

    fun attachLocalVideoView(view: TextureView?) {
        localVideoView = view
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view != null && isCameraOn.get()) {
                    engine.useFrontCamera(isFrontCamera.get())
                    engine.enableCamera(true)
                    engine.startPreview(ZegoCanvas(view))
                } else if (view == null && !isCameraOn.get()) {
                    engine.stopPreview()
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
                val streamId = activeRemoteStreamId ?: return@runOnMain
                if (view != null) {
                    engine.startPlayingStream(streamId, ZegoCanvas(view))
                } else {
                    engine.startPlayingStream(streamId)
                }
                engine.muteAllPlayStreamAudio(false)
                engine.mutePlayStreamAudio(streamId, false)
                engine.setPlayVolume(streamId, 100)
                engine.muteSpeaker(false)
                engine.setAudioRouteToSpeaker(isSpeakerOn.get())
            } catch (e: Throwable) {
                Log.w(TAG, "attachRemoteVideoView warning: ${e.message}")
            }
        }
    }

    private fun hasRecordAudioPermission(context: Context?): Boolean {
        val ctx = context ?: appContextRef ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun configureVoiceAudioPipeline(engine: ZegoExpressEngine, speaker: Boolean) {
        try {
            engine.setAudioDeviceMode(ZegoAudioDeviceMode.COMMUNICATION)
        } catch (_: Throwable) {}
        try {
            engine.enableAEC(true)
            engine.enableANS(true)
            engine.enableAGC(true)
        } catch (_: Throwable) {}
        try {
            engine.muteSpeaker(false)
            engine.muteAllPlayStreamAudio(false)
            engine.setAudioRouteToSpeaker(speaker)
        } catch (_: Throwable) {}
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
     * Initialize Zego Express Engine (Thread-safe single-flight)
     */
    fun initEngine(context: Context, callback: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx

        if (isInitialized.get() && zegoEngine != null) {
            callback?.invoke(true)
            return
        }

        val shouldStartInit = synchronized(initLock) {
            if (isInitialized.get() && zegoEngine != null) {
                false
            } else {
                if (callback != null) pendingInitCallbacks.add(callback)
                if (isInitializing.compareAndSet(false, true)) {
                    true
                } else {
                    false
                }
            }
        }

        if (isInitialized.get() && zegoEngine != null && !shouldStartInit) {
            synchronized(initLock) { pendingInitCallbacks.clear() }
            callback?.invoke(true)
            return
        }

        if (!shouldStartInit) return

        CloudflareClient.getZegoConfig(appCtx) { _, appId, appSign ->
            val finalAppId = if (appId > 0L) appId else DEFAULT_APP_ID
            val finalAppSign = if (appSign.isNotEmpty()) appSign else DEFAULT_APP_SIGN

            runOnMain {
                try {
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
                    val profile = ZegoEngineProfile().apply {
                        this.appID = finalAppId
                        this.appSign = finalAppSign
                        this.scenario = ZegoScenario.STANDARD_VIDEO_CALL
                        this.application = app
                    }

                    zegoEngine = ZegoExpressEngine.createEngine(profile, object : IZegoEventHandler() {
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
                                        val streamToPublish = pendingPublishStreamId
                                        val targetPublishRoom = pendingPublishRoomId
                                        val engine = zegoEngine
                                        if (engine != null &&
                                            streamToPublish != null &&
                                            targetPublishRoom == joinedRoom &&
                                            hasRecordAudioPermission(appContextRef)
                                        ) {
                                            try {
                                                configureVoiceAudioPipeline(engine, isSpeakerOn.get())
                                                engine.enableAudioCaptureDevice(true)
                                                val shouldMuteMic = !pendingMicUnmute || isMicMuted.get()
                                                engine.muteMicrophone(shouldMuteMic)
                                                isMicMuted.set(shouldMuteMic)
                                                if (isCameraOn.get()) {
                                                    engine.useFrontCamera(isFrontCamera.get())
                                                    engine.enableCamera(true)
                                                    localVideoView?.let { engine.startPreview(ZegoCanvas(it)) }
                                                }
                                                if (!isPublishing.get()) {
                                                    engine.startPublishingStream(streamToPublish)
                                                    isPublishing.set(true)
                                                }
                                            } catch (pe: Throwable) {
                                                Log.w(TAG, "Deferred stream publish warning: ${pe.message}")
                                            }
                                        }
                                        onCallConnected?.invoke()
                                    } else if (reason == ZegoRoomStateChangedReason.LOGOUT) {
                                        if (roomID == null || roomID == loggedInRoomId) {
                                            loggedInRoomId = ""
                                        }
                                        if (roomID == null || (currentRoomId.isNotEmpty() && roomID == currentRoomId)) {
                                            onCallDisconnected?.invoke("تم إنهاء جلسة Zego")
                                        }
                                    } else if (errorCode != 0) {
                                        Log.w(TAG, "Zego room error: $errorCode reason=$reason")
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
                                    if (pendingPublishStreamId == streamID && loggedInRoomId == currentRoomId && hasRecordAudioPermission(appContextRef)) {
                                        try {
                                            configureVoiceAudioPipeline(eg, isSpeakerOn.get())
                                            eg.enableAudioCaptureDevice(true)
                                            eg.muteMicrophone(isMicMuted.get())
                                            eg.startPublishingStream(streamID)
                                            isPublishing.set(true)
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
                                        eg.muteSpeaker(false)
                                        eg.muteAllPlayStreamAudio(false)
                                        eg.mutePlayStreamAudio(streamID, false)
                                        eg.setPlayVolume(streamID, 100)
                                        eg.setAudioRouteToSpeaker(isSpeakerOn.get())
                                        appContextRef?.let { ctx ->
                                            RealVoipEngine.setSpeaker(ctx, isSpeakerOn.get())
                                        }
                                    } catch (_: Throwable) {}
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
                                    if (updateType == ZegoUpdateType.ADD) {
                                        Log.d(TAG, "Remote Zego stream added: $streamId from $remoteUserId")
                                        activeRemoteStreamId = streamId
                                        remoteUserStreams[remoteUserId.lowercase()] = streamId
                                        val isUserMuted = mutedRemoteUsers.contains(remoteUserId.lowercase())
                                        try {
                                            val eg = zegoEngine
                                            if (eg != null) {
                                                configureVoiceAudioPipeline(eg, isSpeakerOn.get())
                                                val rView = remoteVideoView
                                                if (rView != null) {
                                                    eg.startPlayingStream(streamId, ZegoCanvas(rView))
                                                } else {
                                                    eg.startPlayingStream(streamId)
                                                }
                                                eg.mutePlayStreamAudio(streamId, isUserMuted)
                                                eg.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
                                            }
                                        } catch (_: Throwable) {}
                                        try { onRemoteStreamActiveChanged?.invoke(true) } catch (_: Throwable) {}
                                        try { onRemoteUserJoined?.invoke(remoteUserId) } catch (_: Throwable) {}
                                    } else if (updateType == ZegoUpdateType.DELETE) {
                                        Log.d(TAG, "Remote Zego stream removed: $streamId")
                                        if (activeRemoteStreamId == streamId) {
                                            activeRemoteStreamId = null
                                        }
                                        remoteUserStreams.remove(remoteUserId.lowercase())
                                        try {
                                            zegoEngine?.stopPlayingStream(streamId)
                                        } catch (_: Throwable) {}
                                        try { onRemoteStreamActiveChanged?.invoke(activeRemoteStreamId != null) } catch (_: Throwable) {}
                                        try { onRemoteUserLeft?.invoke(remoteUserId) } catch (_: Throwable) {}
                                    }
                                }
                            }
                        }
                    })

                    isInitialized.set(zegoEngine != null)
                    Log.d(TAG, "ZegoExpressEngine initialized=${isInitialized.get()} appId=$finalAppId")
                    dispatchInitCallbacks(isInitialized.get())
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to initialize Zego engine: ${e.message}", e)
                    isInitialized.set(false)
                    dispatchInitCallbacks(false)
                }
            }
        }
    }

    private fun sanitizeId(raw: String, prefix: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_]"), "_").trim('_')
        if (cleaned.isEmpty()) {
            return "${prefix}_${abs(raw.hashCode().toLong())}".take(64)
        }
        if (cleaned.length <= 64) return cleaned
        val hashPart = abs(cleaned.hashCode().toLong()).toString(36).take(7)
        val tailPart = cleaned.takeLast(12)
        val headPart = cleaned.take(64 - hashPart.length - tailPart.length - 2)
        return "${headPart}_${hashPart}_${tailPart}"
    }

    /**
     * Join Watch Party room in safe Audience Mode (Listen-only by default, no mic capturing, no crash)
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

        initEngine(appCtx) { success ->
            if (!success || zegoEngine == null) return@initEngine
            runOnMain {
                try {
                    val engine = zegoEngine ?: return@runOnMain
                    val safeUserId = if (isStealthMode) {
                        "stealth_${System.currentTimeMillis() % 1000000}"
                    } else {
                        sanitizeId(userId, "u")
                    }
                    currentSafeUserId = safeUserId
                    val safeUserName = if (isStealthMode) {
                        "stealth"
                    } else {
                        userName.ifBlank { safeUserId }
                    }

                    if (currentRoomId.isNotEmpty() && currentRoomId != safeRoomId) {
                        try {
                            if (isPublishing.get()) {
                                engine.stopPublishingStream()
                                isPublishing.set(false)
                            }
                            engine.logoutRoom(currentRoomId)
                        } catch (_: Throwable) {}
                        loggedInRoomId = ""
                    }

                    val alreadyInRoom = currentRoomId == safeRoomId
                    currentRoomId = safeRoomId

                    val user = ZegoUser(safeUserId, safeUserName)
                    val roomConfig = ZegoRoomConfig().apply {
                        isUserStatusNotify = !isStealthMode
                    }

                    // Audience Mode: mute mic, do not record or publish, keep video/audio playing cleanly
                    try {
                        engine.setAudioDeviceMode(ZegoAudioDeviceMode.GENERAL)
                    } catch (_: Throwable) {}
                    try {
                        engine.muteSpeaker(false)
                        engine.muteAllPlayStreamAudio(false)
                        engine.muteMicrophone(true)
                        isMicMuted.set(true)
                        engine.enableCamera(false)
                        isCameraOn.set(false)
                        engine.setAudioRouteToSpeaker(true)
                        isSpeakerOn.set(true)
                    } catch (_: Throwable) {}

                    if (!alreadyInRoom) {
                        engine.loginRoom(safeRoomId, user, roomConfig)
                    }
                    Log.d(TAG, "Zego watch party room joined in audience mode: safeRoomId=$safeRoomId")
                } catch (e: Throwable) {
                    Log.w(TAG, "joinWatchParty non-fatal warning: ${e.message}")
                }
            }
        }
    }

    /**
     * Start publishing audio when user activates Walkie-Talkie Intercom (On-demand with explicit permission)
     */
    fun startPublishingAudio(context: Context? = null, roomId: String, userId: String) {
        val appCtx = context?.applicationContext ?: context ?: appContextRef
        if (appCtx != null) appContextRef = appCtx

        if (!hasRecordAudioPermission(appCtx)) {
            Log.w(TAG, "startPublishingAudio skipped: RECORD_AUDIO not granted")
            return
        }

        val safeRoomId = sanitizeId(roomId, "room")
        val safeUserId = sanitizeId(userId, "u")
        currentSafeUserId = safeUserId
        val streamId = "s_${safeRoomId}_${safeUserId}"

        pendingPublishRoomId = safeRoomId
        pendingPublishStreamId = streamId
        pendingMicUnmute = true
        isMicMuted.set(false)

        val engine = zegoEngine
        if (engine == null && appCtx != null) {
            initEngine(appCtx) { success ->
                if (success && zegoEngine != null && pendingMicUnmute) {
                    runOnMain {
                        try {
                            val eg = zegoEngine ?: return@runOnMain
                            if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                            if (currentRoomId != safeRoomId) {
                                if (currentRoomId.isNotEmpty()) {
                                    try {
                                        if (isPublishing.get()) {
                                            eg.stopPublishingStream()
                                            isPublishing.set(false)
                                        }
                                        eg.logoutRoom(currentRoomId)
                                    } catch (_: Throwable) {}
                                    loggedInRoomId = ""
                                }
                                val user = ZegoUser(safeUserId, safeUserId)
                                val roomConfig = ZegoRoomConfig().apply { isUserStatusNotify = true }
                                currentRoomId = safeRoomId
                                eg.loginRoom(safeRoomId, user, roomConfig)
                            } else if (loggedInRoomId == safeRoomId) {
                                configureVoiceAudioPipeline(eg, isSpeakerOn.get())
                                eg.enableAudioCaptureDevice(true)
                                eg.muteMicrophone(false)
                                isMicMuted.set(false)
                                if (!isPublishing.get()) {
                                    eg.startPublishingStream(streamId)
                                    isPublishing.set(true)
                                }
                            }
                        } catch (e: Throwable) {
                            Log.w(TAG, "startPublishingAudio deferred error: ${e.message}")
                        }
                    }
                }
            }
            return
        }

        runOnMain {
            try {
                val eg = zegoEngine ?: return@runOnMain
                if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                if (currentRoomId != safeRoomId) {
                    if (currentRoomId.isNotEmpty()) {
                        try {
                            if (isPublishing.get()) {
                                eg.stopPublishingStream()
                                isPublishing.set(false)
                            }
                            eg.logoutRoom(currentRoomId)
                        } catch (_: Throwable) {}
                        loggedInRoomId = ""
                    }
                    val user = ZegoUser(safeUserId, safeUserId)
                    val roomConfig = ZegoRoomConfig().apply { isUserStatusNotify = true }
                    currentRoomId = safeRoomId
                    eg.loginRoom(safeRoomId, user, roomConfig)
                } else if (loggedInRoomId == safeRoomId) {
                    configureVoiceAudioPipeline(eg, isSpeakerOn.get())
                    eg.enableAudioCaptureDevice(true)
                    eg.muteMicrophone(false)
                    isMicMuted.set(false)
                    if (!isPublishing.get()) {
                        eg.startPublishingStream(streamId)
                        isPublishing.set(true)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "startPublishingAudio error: ${e.message}")
            }
        }
    }

    fun startPublishingAudio(roomId: String, userId: String) {
        startPublishingAudio(null, roomId, userId)
    }

    /**
     * Ensure publishing starts/resumes cleanly after runtime RECORD_AUDIO permission is granted
     */
    fun ensureAudioPublishingAfterPermission(context: Context, roomId: String, userId: String, muted: Boolean) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        if (!hasRecordAudioPermission(appCtx)) {
            Log.w(TAG, "ensureAudioPublishingAfterPermission skipped: RECORD_AUDIO not granted")
            return
        }
        val safeRoomId = sanitizeId(roomId, "room")
        val rawUid = if (userId.isBlank() || userId == "user_me") "u_${System.currentTimeMillis() % 100000}" else userId
        val safeUserId = sanitizeId(rawUid, "u")
        currentSafeUserId = safeUserId
        val streamId = "s_${safeRoomId}_${safeUserId}"
        pendingPublishRoomId = safeRoomId
        pendingPublishStreamId = streamId
        pendingMicUnmute = !muted
        isMicMuted.set(muted)

        try {
            val engine = zegoEngine
            if (engine == null) {
                initEngine(appCtx) { ok ->
                    if (ok && zegoEngine != null) {
                        runOnMain {
                            try {
                                val eg = zegoEngine ?: return@runOnMain
                                if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                                configureVoiceAudioPipeline(eg, isSpeakerOn.get())
                                if (currentRoomId != safeRoomId) {
                                    val user = ZegoUser(safeUserId, safeUserId)
                                    currentRoomId = safeRoomId
                                    loggedInRoomId = ""
                                    eg.loginRoom(safeRoomId, user, ZegoRoomConfig().apply { isUserStatusNotify = true })
                                } else if (loggedInRoomId == safeRoomId) {
                                    eg.enableAudioCaptureDevice(true)
                                    eg.muteMicrophone(muted)
                                    isMicMuted.set(muted)
                                    if (!isPublishing.get()) {
                                        eg.startPublishingStream(streamId)
                                        isPublishing.set(true)
                                    }
                                }
                            } catch (_: Throwable) {}
                        }
                    }
                }
            } else {
                runOnMain {
                    try {
                        configureVoiceAudioPipeline(engine, isSpeakerOn.get())
                        engine.enableAudioCaptureDevice(true)
                        engine.muteMicrophone(muted)
                        isMicMuted.set(muted)
                        if (loggedInRoomId == safeRoomId && !isPublishing.get()) {
                            engine.startPublishingStream(streamId)
                            isPublishing.set(true)
                        }
                    } catch (_: Throwable) {}
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "ensureAudioPublishingAfterPermission error: ${e.message}")
        }
    }

    /**
     * Stop publishing audio when user releases Walkie-Talkie Intercom
     */
    fun stopPublishingAudio() {
        pendingMicUnmute = false
        pendingPublishStreamId = null
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                engine.muteMicrophone(true)
                isMicMuted.set(true)
                if (isPublishing.get()) {
                    engine.stopPublishingStream()
                    isPublishing.set(false)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "stopPublishingAudio error: ${e.message}")
            }
        }
    }

    /**
     * Start or join a voice or video call session via Zego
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

        isSpeakerOn.set(isVideo)
        isCameraOn.set(isVideo)
        activeRemoteStreamId = null
        try { onRemoteStreamActiveChanged?.invoke(false) } catch (_: Throwable) {}

        initEngine(appCtx) { success ->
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
                    currentSafeUserId = safeUserId
                    val safeUserName = userName.ifBlank { safeUserId }

                    if (currentRoomId.isNotEmpty() && currentRoomId != safeRoomId) {
                        try {
                            if (isPublishing.get()) {
                                engine.stopPublishingStream()
                                isPublishing.set(false)
                            }
                            engine.logoutRoom(currentRoomId)
                        } catch (_: Throwable) {}
                        loggedInRoomId = ""
                    } else if (currentRoomId == safeRoomId && loggedInRoomId.isEmpty()) {
                        try {
                            engine.logoutRoom(safeRoomId)
                        } catch (_: Throwable) {}
                    }
                    val alreadyInRoom = currentRoomId == safeRoomId && loggedInRoomId == safeRoomId
                    currentRoomId = safeRoomId

                    val user = ZegoUser(safeUserId, safeUserName)
                    val roomConfig = ZegoRoomConfig().apply {
                        isUserStatusNotify = true
                    }

                    val hasAudioPerm = ContextCompat.checkSelfPermission(
                        appCtx, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    val hasCameraPerm = ContextCompat.checkSelfPermission(
                        appCtx, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED

                    // 1. Configure communication audio & speaker routing cleanly
                    configureVoiceAudioPipeline(engine, isSpeakerOn.get())

                    // 2. Microphone & Camera — activate capture cleanly when permission is granted
                    try {
                        engine.enableAudioCaptureDevice(hasAudioPerm)
                        val mutedNow = !hasAudioPerm
                        engine.muteMicrophone(mutedNow)
                        isMicMuted.set(mutedNow)
                        val enableCam = isVideo && hasCameraPerm
                        engine.useFrontCamera(isFrontCamera.get())
                        engine.enableCamera(enableCam)
                        isCameraOn.set(enableCam)
                        if (enableCam) {
                            localVideoView?.let { engine.startPreview(ZegoCanvas(it)) }
                        } else {
                            engine.stopPreview()
                        }
                    } catch (_: Throwable) {}

                    // 3. Log in to Zego Room safely
                    val streamId = "s_${safeRoomId}_${safeUserId}"
                    pendingPublishRoomId = safeRoomId
                    pendingPublishStreamId = streamId
                    pendingMicUnmute = hasAudioPerm

                    if (!alreadyInRoom) {
                        engine.loginRoom(safeRoomId, user, roomConfig)
                    } else if (hasAudioPerm) {
                        try {
                            engine.enableAudioCaptureDevice(true)
                            engine.muteMicrophone(false)
                            if (!isPublishing.get()) {
                                engine.startPublishingStream(streamId)
                                isPublishing.set(true)
                            }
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
        try {
            zegoEngine?.let { engine ->
                if (!muted) engine.enableAudioCaptureDevice(true)
                engine.muteMicrophone(muted)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "setMicrophoneMute error: ${e.message}")
        }
    }

    /**
     * Enable / Disable speakerphone
     */
    fun setSpeakerEnabled(context: Context, enabled: Boolean) {
        isSpeakerOn.set(enabled)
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

    /**
     * Enable / Disable camera
     */
    fun setCameraEnabled(enabled: Boolean) {
        isCameraOn.set(enabled)
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                engine.enableCamera(enabled)
                if (enabled) {
                    engine.useFrontCamera(isFrontCamera.get())
                    localVideoView?.let { engine.startPreview(ZegoCanvas(it)) }
                } else {
                    engine.stopPreview()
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
        try {
            zegoEngine?.useFrontCamera(next)
        } catch (e: Throwable) {
            Log.w(TAG, "switchCamera error: ${e.message}")
        }
    }

    fun setAudioProcessingOptions(ans: Boolean, aec: Boolean, agc: Boolean) {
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
        val cleanKey = sanitizeId(userId, "u").lowercase()
        val rawKey = userId.trim().lowercase()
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
                val streamId = remoteUserStreams[cleanKey]
                    ?: remoteUserStreams[rawKey]
                    ?: if (currentRoomId.isNotEmpty() && cleanKey.isNotEmpty()) "s_${currentRoomId}_${cleanKey}" else null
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
     * Leave call and clean up all room session resources (Idempotent & non-blocking)
     */
    fun endCall(context: Context? = null, roomId: String = currentRoomId) {
        // Clear callbacks immediately so async LOGOUT never triggers stale listeners
        onCallConnected = null
        onCallDisconnected = null
        onRemoteUserJoined = null
        onRemoteUserLeft = null
        onRemoteStreamActiveChanged = null

        val resolvedParamRoom = if (roomId.isNotEmpty()) sanitizeId(roomId, "room") else ""
        val targetRoom = when {
            currentRoomId.isNotEmpty() -> currentRoomId
            loggedInRoomId.isNotEmpty() -> loggedInRoomId
            else -> resolvedParamRoom
        }
        val wasPublishing = isPublishing.getAndSet(false)
        val prevRemoteStream = activeRemoteStreamId

        pendingMicUnmute = false
        pendingPublishStreamId = null
        pendingPublishRoomId = null
        isMicMuted.set(false)
        isCameraOn.set(false)
        isSpeakerOn.set(false)
        activeRemoteStreamId = null
        remoteUserStreams.clear()
        mutedRemoteUsers.clear()
        localVideoView = null
        remoteVideoView = null
        currentRoomId = ""
        loggedInRoomId = ""
        currentSafeUserId = ""

        if (targetRoom.isEmpty() && !wasPublishing && prevRemoteStream == null) {
            return
        }

        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (wasPublishing) {
                    try { engine.stopPublishingStream() } catch (_: Throwable) {}
                }
                prevRemoteStream?.let {
                    try { engine.stopPlayingStream(it) } catch (_: Throwable) {}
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
