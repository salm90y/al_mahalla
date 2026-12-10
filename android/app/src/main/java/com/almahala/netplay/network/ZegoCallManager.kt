package com.almahala.netplay.network

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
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
 * and Watch-Party Rooms (YouTube / Movies / TV Channels / M3U).
 *
 * Uses ZegoAudioDeviceMode.COMMUNICATION across all rooms and lets Zego Express SDK
 * exclusively manage AudioManager + speaker routing without interference.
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
    @Volatile private var activeZegoLoginTargetRoomId: String = ""
    @Volatile private var activeRoomType: String = "watch_party"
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

    // Telemetry & live diagnostic state fields
    @Volatile private var lastZegoConfigStatus: String = "VALID"
    @Volatile private var lastAppIdPrefix: String = "EMPTY"
    @Volatile private var lastAppSignStatus: String = "EMPTY"
    @Volatile private var lastLoginResultText: String = "IDLE"
    @Volatile private var lastLoginErrorCode: Int = 0
    @Volatile private var lastPublishStateText: String = "NO_PUBLISH"
    @Volatile private var lastPublishErrorCode: Int = 0
    @Volatile private var lastPlayStateText: String = "NO_PLAY"
    @Volatile private var lastPlayErrorCode: Int = 0
    @Volatile private var lastVideoResolutionText: String = "0x0"
    @Volatile private var lastDiagnosticNote: String = ""

    // Live runtime credential & Token04 auth tracking
    @Volatile private var activeEngineAppId: Long = 0L
    @Volatile private var activeEngineAppSign: String = ""
    @Volatile private var activeZegoToken: String = ""
    @Volatile private var activeZegoAuthMode: String = "appsign"
    @Volatile private var serverHasTokenSecret: Boolean = false
    @Volatile private var forceTokenOnlyEngine: Boolean = false
    @Volatile private var overrideFallbackAppSign: String = ""
    @Volatile private var lastConfigFetchMs: Long = 0L
    private val zegoNetworkExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    // 1-to-1 Call publish targets
    @Volatile private var pendingPublishRoomId: String? = null
    @Volatile private var pendingPublishStreamId: String? = null
    @Volatile private var pendingMicUnmute: Boolean = false

    // Watch-Party independent tracks (Mic Walkie-Talkie & Room Camera)
    private val isWatchPartyAudioOn = AtomicBoolean(false)
    private val isWatchPartyCameraOn = AtomicBoolean(false)

    private val isPublishing = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isSpeakerOn = AtomicBoolean(true)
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

    // Live Diagnostic Card Compose observable state
    var engineCreatedState by mutableStateOf(false)
        private set
    var appIdPrefixState by mutableStateOf("EMPTY")
        private set
    var appSignStatusState by mutableStateOf("EMPTY")
        private set
    var activeRoomIdState by mutableStateOf("")
        private set
    var roomStateTextState by mutableStateOf("IDLE")
        private set
    var loginErrorCodeState by mutableIntStateOf(0)
        private set
    var localStreamIdState by mutableStateOf("")
        private set
    var publishStateTextState by mutableStateOf("NO_PUBLISH")
        private set
    var micMutedState by mutableStateOf(true)
        private set
    var publishErrorCodeState by mutableIntStateOf(0)
        private set
    var remoteStreamsSummaryState by mutableStateOf("0 (none)")
        private set
    var playerStateTextState by mutableStateOf("NO_PLAY")
        private set
    var playErrorCodeState by mutableIntStateOf(0)
        private set
    var lastDiagnosticNoteState by mutableStateOf("")
        private set
    var zegoAuthModeState by mutableStateOf("appsign")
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
    private val remoteVideoResolutions = ConcurrentHashMap<String, String>()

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

    private fun resolveConfigKeysSnapshot(context: Context): Pair<Long, String> {
        val appCtx = context.applicationContext ?: context
        val zegoCachePrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clientPrefs = appCtx.getSharedPreferences("ps1_cloudflare_prefs", Context.MODE_PRIVATE)
        val cachedAppId = clientPrefs.getLong("zego_app_id", 0L).let {
            if (it > 0L) it else zegoCachePrefs.getLong("app_id", 0L)
        }
        val cachedAppSign = clientPrefs.getString("zego_app_sign", "").orEmpty().trim().ifEmpty {
            zegoCachePrefs.getString("app_sign", "").orEmpty().trim()
        }
        val cachedAuthMode = clientPrefs.getString("zego_auth_mode", activeZegoAuthMode).orEmpty().ifBlank { "appsign" }
        if (activeZegoAuthMode.isBlank()) activeZegoAuthMode = cachedAuthMode
        val finalAppId = if (cachedAppId > 0L) cachedAppId else DEFAULT_APP_ID
        val finalAppSign = (if (cachedAppSign.isNotEmpty()) cachedAppSign else if (cachedAuthMode == "token") "" else DEFAULT_APP_SIGN).trim()
        lastAppIdPrefix = if (finalAppId > 0L) finalAppId.toString() else "EMPTY"
        lastAppSignStatus = when {
            forceTokenOnlyEngine || (activeZegoAuthMode.equals("token", ignoreCase = true) && activeZegoToken.isNotEmpty()) -> "TOKEN_AUTH"
            finalAppSign.isNotEmpty() -> "PRESENT(${finalAppSign.take(4)})"
            else -> "EMPTY"
        }
        lastZegoConfigStatus = if (finalAppId > 0L && (finalAppSign.isNotEmpty() || activeZegoToken.isNotEmpty())) "VALID" else "MISSING"
        return Pair(finalAppId, finalAppSign)
    }

    private fun buildZegoRoomConfig(stealth: Boolean): ZegoRoomConfig {
        return ZegoRoomConfig().apply {
            isUserStatusNotify = !stealth
            val tok = activeZegoToken.trim()
            val shouldUseToken = tok.isNotEmpty() && (
                forceTokenOnlyEngine ||
                    activeEngineAppSign.isEmpty() ||
                    activeZegoAuthMode.equals("token", ignoreCase = true)
                )
            if (shouldUseToken) {
                token = tok
            }
        }
    }

    private fun syncDiagnosticStates(note: String? = null) {
        if (note != null) {
            lastDiagnosticNote = note
        }
        val snapshotNote = lastDiagnosticNote
        val snapshotAuthMode = activeZegoAuthMode
        val snapshotStreams = remoteUserStreams.values.distinct()
        val streamsLabel = "${snapshotStreams.size} (${snapshotStreams.joinToString(", ").ifEmpty { "none" }})"
        runOnMain {
            engineCreatedState = zegoEngine != null && isInitialized.get()
            appIdPrefixState = lastAppIdPrefix
            appSignStatusState = lastAppSignStatus
            zegoAuthModeState = snapshotAuthMode
            activeRoomIdState = currentRoomId.ifEmpty { loggedInRoomId }
            roomStateTextState = lastLoginResultText
            loginErrorCodeState = lastLoginErrorCode
            localStreamIdState = pendingPublishStreamId.orEmpty()
            publishStateTextState = lastPublishStateText
            micMutedState = isMicMuted.get()
            publishErrorCodeState = lastPublishErrorCode
            remoteStreamsSummaryState = streamsLabel
            playerStateTextState = lastPlayStateText
            playErrorCodeState = lastPlayErrorCode
            lastDiagnosticNoteState = snapshotNote
        }
    }

    var onCallConnected: (() -> Unit)? = null
    var onCallDisconnected: ((String) -> Unit)? = null
    var onRemoteUserJoined: ((String) -> Unit)? = null
    var onRemoteUserLeft: ((String) -> Unit)? = null
    var onRemoteStreamActiveChanged: ((Boolean) -> Unit)? = null
    var onRemoteVideoEnabledChanged: ((Boolean) -> Unit)? = null
    var onRemoteCameraStreamChanged: ((String, Boolean) -> Unit)? = null

    fun isRoomActive(): Boolean = currentRoomId.isNotEmpty() || loggedInRoomId.isNotEmpty()

    fun isRemoteStreamActive(): Boolean = activeRemoteStreamId != null

    fun isRemoteVideoEnabled(): Boolean = isRemoteVideoOn

    fun hasWatchPartyRemoteStream(userId: String): Boolean = findRemoteStreamIdForUser(userId) != null

    fun isWatchPartyRemoteCameraOpen(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        if (remoteCameraOpenKeys[rawKey] == true || remoteCameraOpenKeys[alphaKey] == true) return true
        val streamId = findRemoteStreamIdForUser(userId) ?: return false
        return remoteVideoReadyStreams.contains(streamId)
    }

    fun isWatchPartyVideoReady(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        if (remoteVideoReadyKeys[rawKey] == true || remoteVideoReadyKeys[alphaKey] == true) return true
        val streamId = findRemoteStreamIdForUser(userId) ?: return false
        return remoteVideoReadyStreams.contains(streamId)
    }

    private fun normalizeKey(raw: String): String = raw.trim().lowercase()

    private fun normalizeAlphaKey(raw: String): String {
        val cleaned = raw.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_')
        return cleaned.ifEmpty { "u_${abs(raw.trim().hashCode().toLong())}" }
    }

    private fun buildStreamId(roomId: String, userId: String): String {
        val cleanRoom = roomId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_')
            .ifEmpty { "r_${abs(roomId.hashCode().toLong())}" }
        val cleanUser = userId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_')
            .ifEmpty { "u_${abs(userId.hashCode().toLong())}" }
        val combined = "s_${cleanRoom}_${cleanUser}"
        return if (combined.length <= 128) combined else {
            val hashPart = abs(combined.hashCode().toLong()).toString(36).take(7)
            "${combined.take(100)}_${hashPart}"
        }
    }

    private fun resolveUnifiedUserId(context: Context, rawUserId: String, isStealthMode: Boolean): String {
        if (isStealthMode) {
            return "stealth_${System.currentTimeMillis() % 1000000}"
        }
        val trimmed = rawUserId.trim()
        if (trimmed.isNotEmpty() && !trimmed.equals("user_me", ignoreCase = true)) {
            return trimmed
        }
        val fromClient = CloudflareClient.getCurrentUserId(context).trim()
        if (fromClient.isNotEmpty() && !fromClient.equals("user_me", ignoreCase = true)) {
            return fromClient
        }
        return CloudflareClient.getCurrentUsername(context).trim().ifEmpty { "guest_user" }
    }

    private fun findRemoteStreamIdForUser(userId: String): String? {
        if (userId.isBlank()) return null
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        return remoteUserStreams[rawKey]
            ?: remoteUserStreams[alphaKey]
            ?: remoteUserStreams.entries.firstOrNull { (k, v) ->
                k == rawKey ||
                    k == alphaKey ||
                    v.endsWith("_$alphaKey", ignoreCase = true) ||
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

    private fun pushTelemetry(forceImmediate: Boolean = false) {
        val ctx = appContextRef ?: return
        if (lastAppIdPrefix == "EMPTY" || lastAppSignStatus == "EMPTY") {
            resolveConfigKeysSnapshot(ctx)
        }
        syncDiagnosticStates()

        val rId = currentRoomId.trim()
        val uId = currentSafeUserId.trim()
            .ifEmpty { CloudflareClient.getCurrentUserId(ctx).trim() }
            .ifEmpty { CloudflareClient.getCurrentUsername(ctx).trim() }

        if (rId.isEmpty() || uId.isEmpty()) {
            Log.w(TAG, "[ZEGO-DIAG] pushTelemetry skipped: roomId='$rId' userId='$uId'")
            syncDiagnosticStates("telemetry_skipped: roomId='$rId' userId='$uId'")
            return
        }

        val streamsDesc = if (remoteUserStreams.isEmpty()) {
            "NO_STREAMS"
        } else {
            remoteUserStreams.entries.distinctBy { it.value }.joinToString(",") { (uid, sId) ->
                val res = remoteVideoResolutions[sId] ?: if (remoteVideoReadyStreams.contains(sId)) "VIDEO_OK" else "AUDIO_OR_PENDING"
                "$uid->$sId($res)"
            }
        }
        val engineFlag = zegoEngine != null && isInitialized.get()
        val pubSummary = "State=$lastPublishStateText | engine=$engineFlag | appId=$lastAppIdPrefix | sign=$lastAppSignStatus | stream=${pendingPublishStreamId ?: "none"} | pub=${isPublishing.get()} | micMuted=${isMicMuted.get()} | camOn=${isCameraOn.get()} | err=$lastPublishErrorCode | note=${lastDiagnosticNote.take(80)}"
        val playSummary = "State=$lastPlayStateText | streams=[$streamsDesc] | res=$lastVideoResolutionText | err=$lastPlayErrorCode"

        ZegoTelemetryReporter.report(
            context = ctx,
            userId = uId,
            userName = currentDisplayName.ifBlank { uId },
            roomId = rId,
            roomType = activeRoomType,
            zegoConfigStatus = lastZegoConfigStatus,
            loginResult = lastLoginResultText,
            loginErrorCode = lastLoginErrorCode,
            publishStatus = pubSummary,
            publishErrorCode = lastPublishErrorCode,
            playStatus = playSummary,
            playErrorCode = lastPlayErrorCode,
            videoResolution = lastVideoResolutionText,
            forceImmediate = forceImmediate
        )
    }

    fun reportRoomEventTelemetry(
        context: Context,
        roomId: String,
        userId: String,
        userName: String,
        roomType: String,
        eventTag: String,
        forceImmediate: Boolean = true
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        resolveConfigKeysSnapshot(appCtx)

        val cleanRoomId = roomId.trim()
        val cleanUserId = resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        val cleanUserName = userName.trim().ifEmpty { cleanUserId }
        val cleanRoomType = roomType.trim().ifEmpty { activeRoomType.ifEmpty { "watch_party" } }
        if (cleanRoomId.isNotEmpty() && currentRoomId.isEmpty()) {
            currentRoomId = cleanRoomId
        }
        if (cleanUserId.isNotEmpty() && currentSafeUserId.isEmpty()) {
            currentSafeUserId = cleanUserId
        }
        if (cleanUserName.isNotEmpty() && currentDisplayName.isEmpty()) {
            currentDisplayName = cleanUserName
        }
        if (cleanRoomId.isNotEmpty() && cleanUserId.isNotEmpty() && pendingPublishStreamId.isNullOrEmpty()) {
            pendingPublishRoomId = cleanRoomId
            pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserId)
        }
        syncDiagnosticStates(eventTag)

        val engineFlag = zegoEngine != null && isInitialized.get()
        val streamsDesc = if (remoteUserStreams.isEmpty()) {
            "NO_STREAMS"
        } else {
            remoteUserStreams.entries.distinctBy { it.value }.joinToString(",") { (uid, sId) -> "$uid->$sId" }
        }
        ZegoTelemetryReporter.report(
            context = appCtx,
            userId = cleanUserId,
            userName = cleanUserName,
            roomId = cleanRoomId,
            roomType = cleanRoomType,
            zegoConfigStatus = lastZegoConfigStatus,
            loginResult = lastLoginResultText,
            loginErrorCode = lastLoginErrorCode,
            publishStatus = "$eventTag | state=$lastPublishStateText | engine=$engineFlag | appId=$lastAppIdPrefix | sign=$lastAppSignStatus | stream=${pendingPublishStreamId ?: "pending"} | micMuted=${isMicMuted.get()} | camOn=${isCameraOn.get()}",
            publishErrorCode = lastPublishErrorCode,
            playStatus = "State=$lastPlayStateText | streams=[$streamsDesc] | res=$lastVideoResolutionText",
            playErrorCode = lastPlayErrorCode,
            videoResolution = lastVideoResolutionText,
            forceImmediate = forceImmediate
        )
    }

    fun reportRoomPermissionsTelemetry(
        context: Context,
        roomId: String,
        userId: String,
        userName: String,
        roomType: String
    ) {
        reportRoomEventTelemetry(
            context = context,
            roomId = roomId,
            userId = userId,
            userName = userName,
            roomType = roomType,
            eventTag = "PERM_CHECK",
            forceImmediate = true
        )
    }

    private fun preferredCommunicationAudioDeviceMode(): ZegoAudioDeviceMode {
        return try {
            ZegoAudioDeviceMode.COMMUNICATION
        } catch (_: Throwable) {
            ZegoAudioDeviceMode.AUTO
        }
    }

    /**
     * Enforce ZegoAudioDeviceMode.COMMUNICATION cleanly so Zego owns AudioManager across ALL rooms and calls.
     */
    private fun ensureCommunicationAudioDeviceMode(engine: ZegoExpressEngine) {
        val targetMode = preferredCommunicationAudioDeviceMode()
        if (currentAudioDeviceMode != targetMode &&
            loggedInRoomId.isEmpty() &&
            !isPublishing.get() &&
            remoteUserStreams.isEmpty()
        ) {
            try {
                engine.setAudioDeviceMode(targetMode)
                currentAudioDeviceMode = targetMode
                Log.d(TAG, "[ZEGO-AUDIO] AudioDeviceMode set to $targetMode")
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
        val alphaKey = normalizeAlphaKey(remoteUserId)
        val isUserMuted = mutedRemoteUsers.contains(rawKey) || mutedRemoteUsers.contains(alphaKey)
        try {
            val view = if (isWatchPartyMode) {
                watchPartyRemoteViews[rawKey] ?: watchPartyRemoteViews[alphaKey]
            } else {
                remoteVideoView
            }

            if (view != null && (!view.isAvailable || view.surfaceTexture == null)) {
                // Start audio-only playback immediately, then switch cleanly via stop -> startPlayingStream(canvas) once SurfaceTexture is available
                if (!activePlayingStreams.contains(streamId)) {
                    engine.startPlayingStream(streamId)
                    activePlayingStreams.add(streamId)
                    playingStreamHasCanvas[streamId] = false
                    playingStreamViewIds.remove(streamId)
                    Log.d(TAG, "[ZEGO-PLAY] Started audio-only playback for $streamId while SurfaceTexture initializes")
                }
                engine.muteSpeaker(false)
                engine.muteAllPlayStreamAudio(false)
                engine.muteAllPlayStreamVideo(false)
                engine.mutePlayStreamAudio(streamId, isUserMuted)
                engine.mutePlayStreamVideo(streamId, false)
                engine.setPlayVolume(streamId, if (isUserMuted) 0 else 100)
                engine.setAudioRouteToSpeaker(if (isWatchPartyMode) true else isSpeakerOn.get())

                whenTextureReady(view, "remote_$rawKey") { readyView ->
                    val currentTarget = if (isWatchPartyMode) {
                        watchPartyRemoteViews[rawKey] ?: watchPartyRemoteViews[alphaKey]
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
                engine.setAudioRouteToSpeaker(if (isWatchPartyMode) true else isSpeakerOn.get())
                return
            }

            // Crucial Zego fix: stopPlayingStream before switching audio-only <-> ZegoCanvas
            if (alreadyPlaying && (canvasChanged || forceRebind)) {
                try {
                    engine.stopPlayingStream(streamId)
                } catch (_: Throwable) {}
            }

            if (view != null) {
                lastPlayStateText = "PLAY_REQUESTING"
                engine.startPlayingStream(streamId, buildCanvas(view))
                activePlayingStreams.add(streamId)
                playingStreamHasCanvas[streamId] = true
                playingStreamViewIds[streamId] = viewIdentity
                if (isWatchPartyMode) {
                    watchPartyBoundStreams[rawKey] = Pair(streamId, view)
                    watchPartyBoundStreams[alphaKey] = Pair(streamId, view)
                } else {
                    attachedRemoteSurface = view
                    attachedRemoteStreamId = streamId
                }
                Log.d(TAG, "[ZEGO-PLAY] startPlayingStream($streamId, canvas=$viewIdentity) muted=$isUserMuted user=$remoteUserId")
            } else {
                lastPlayStateText = "PLAY_REQUESTING"
                engine.startPlayingStream(streamId)
                activePlayingStreams.add(streamId)
                playingStreamHasCanvas[streamId] = false
                playingStreamViewIds.remove(streamId)
                if (isWatchPartyMode) {
                    watchPartyBoundStreams[rawKey] = Pair(streamId, null)
                    watchPartyBoundStreams[alphaKey] = Pair(streamId, null)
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
            engine.setAudioRouteToSpeaker(if (isWatchPartyMode) true else isSpeakerOn.get())
            syncDiagnosticStates("playing $streamId (canvas=${view != null})")
        } catch (e: Throwable) {
            Log.e(TAG, "[ZEGO-ERROR] playRemoteStreamSafe failed ($streamId): ${e.message}", e)
            lastPlayStateText = "PLAY_EXCEPTION"
            lastPlayErrorCode = -1
            syncDiagnosticStates("playRemoteStreamSafe error ($streamId): ${e.message}")
            pushTelemetry(forceImmediate = true)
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
        val alphaKey = normalizeAlphaKey(userId)
        if (view != null) {
            watchPartyRemoteViews[rawKey] = view
            watchPartyRemoteViews[alphaKey] = view
        } else {
            watchPartyRemoteViews.remove(rawKey)
            watchPartyRemoteViews.remove(alphaKey)
        }
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                if (view == null && (watchPartyRemoteViews[rawKey] != null || watchPartyRemoteViews[alphaKey] != null)) {
                    return@runOnMain
                }
                val streamId = findRemoteStreamIdForUser(userId)
                if (streamId == null) {
                    if (view != null) {
                        Log.d(TAG, "[ZEGO-PLAY] TextureView ready for $userId, awaiting Zego remote stream ADD")
                    }
                    return@runOnMain
                }
                val existing = watchPartyBoundStreams[rawKey] ?: watchPartyBoundStreams[alphaKey]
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
     * Initialize Zego Express Engine using unified server/cached credentials and ZegoAudioDeviceMode.COMMUNICATION.
     */
    fun initEngine(
        context: Context,
        forWatchParty: Boolean = isWatchPartyMode,
        forVideoCall: Boolean = isCurrentCallVideoMode,
        forceRecreate: Boolean = false,
        callback: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx

        val canModifyEngine = loggedInRoomId.isEmpty() && !isPublishing.get() && remoteUserStreams.isEmpty()
        val needsModeRecreate = zegoEngine != null &&
            initializedForWatchParty != null &&
            initializedForWatchParty != forWatchParty &&
            canModifyEngine

        val shouldRefreshKeysBeforeReuse = canModifyEngine && (
            forceRecreate ||
                activeEngineAppId <= 0L ||
                (System.currentTimeMillis() - lastConfigFetchMs > 15_000L) ||
                (activeZegoAuthMode.equals("token", ignoreCase = true) && activeZegoToken.isEmpty())
            )

        if (!forceRecreate && !needsModeRecreate && !shouldRefreshKeysBeforeReuse && isInitialized.get() && zegoEngine != null) {
            callback?.invoke(true)
            return
        }

        val shouldStartInit = synchronized(initLock) {
            if (callback != null) pendingInitCallbacks.add(callback)
            isInitializing.compareAndSet(false, true)
        }

        if (!shouldStartInit) return

        val (fallbackAppId, fallbackAppSign) = resolveConfigKeysSnapshot(appCtx)
        val zegoCachePrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        syncDiagnosticStates("initEngine fetching live Zego auth (appId=$lastAppIdPrefix)")

        zegoNetworkExecutor.execute {
            val uidForToken = currentSafeUserId.trim()
                .ifEmpty { CloudflareClient.getCurrentUserId(appCtx).trim() }
                .ifEmpty { CloudflareClient.getCurrentUsername(appCtx).trim() }
            val liveAuth = CloudflareClient.fetchZegoAuthSync(
                context = appCtx,
                userId = uidForToken,
                roomId = currentRoomId.trim(),
                forceFresh = true,
                timeoutMs = 2500L
            )
            if (liveAuth.fromServer) {
                lastConfigFetchMs = System.currentTimeMillis()
            }

            val resolvedAppId = if (liveAuth.appId > 0L) liveAuth.appId else fallbackAppId
            val resolvedServerSign = if (overrideFallbackAppSign.isNotEmpty()) {
                overrideFallbackAppSign
            } else {
                liveAuth.appSign.trim().ifEmpty {
                    if (liveAuth.authMode.equals("token", ignoreCase = true)) "" else fallbackAppSign
                }
            }
            if (liveAuth.fromServer && resolvedAppId > 0L && overrideFallbackAppSign.isEmpty()) {
                zegoCachePrefs.edit()
                    .putLong("app_id", resolvedAppId)
                    .putString("app_sign", resolvedServerSign)
                    .apply()
            }

            activeZegoToken = liveAuth.token
            activeZegoAuthMode = liveAuth.authMode
            serverHasTokenSecret = liveAuth.hasServerSecret

            val useTokenOnlyEngine = (forceTokenOnlyEngine && liveAuth.token.isNotEmpty()) ||
                ((liveAuth.preferToken || liveAuth.authMode.equals("token", ignoreCase = true)) && liveAuth.token.isNotEmpty()) ||
                (resolvedServerSign.isEmpty() && liveAuth.token.isNotEmpty())

            val finalAppId = resolvedAppId
            val finalEngineAppSign = if (useTokenOnlyEngine) "" else resolvedServerSign

            lastAppIdPrefix = if (finalAppId > 0L) finalAppId.toString() else "EMPTY"
            lastAppSignStatus = when {
                useTokenOnlyEngine -> "TOKEN_AUTH"
                finalEngineAppSign.isNotEmpty() -> "PRESENT(${finalEngineAppSign.take(4)})"
                else -> "EMPTY"
            }
            lastZegoConfigStatus = if (finalAppId > 0L && (finalEngineAppSign.isNotEmpty() || activeZegoToken.isNotEmpty())) "VALID" else "MISSING"
            syncDiagnosticStates("Zego keys ready (appId=$lastAppIdPrefix auth=$lastAppSignStatus mode=$activeZegoAuthMode)")

            val performCreate = {
                try {
                    val credentialsMatch = zegoEngine != null &&
                        isInitialized.get() &&
                        activeEngineAppId == finalAppId &&
                        activeEngineAppSign == finalEngineAppSign &&
                        (initializedForWatchParty == null || initializedForWatchParty == forWatchParty)

                    if (!forceRecreate && credentialsMatch) {
                        syncDiagnosticStates("initEngine reused live engine (appId=$lastAppIdPrefix)")
                        dispatchInitCallbacks(true)
                    } else {
                        val app = (appCtx as? Application)
                            ?: (appCtx.applicationContext as? Application)
                            ?: (context as? Application)
                        if (app == null || finalAppId <= 0L || (finalEngineAppSign.isEmpty() && activeZegoToken.isEmpty())) {
                            lastZegoConfigStatus = "MISSING"
                            lastLoginResultText = "INIT_FAILED"
                            lastLoginErrorCode = -1
                            Log.e(TAG, "[ZEGO-ERROR] Zego init aborted: app=$app appId=$finalAppId signEmpty=${finalEngineAppSign.isEmpty()} tokenEmpty=${activeZegoToken.isEmpty()}")
                            isInitialized.set(false)
                            syncDiagnosticStates("init aborted: missing Zego credentials appId=$finalAppId")
                            pushTelemetry(forceImmediate = true)
                            dispatchInitCallbacks(false)
                        } else {
                            val targetScenario = if (forWatchParty) {
                                ZegoScenario.STANDARD_VOICE_CALL
                            } else if (forVideoCall) {
                                ZegoScenario.STANDARD_VIDEO_CALL
                            } else {
                                ZegoScenario.STANDARD_VOICE_CALL
                            }
                            val profile = ZegoEngineProfile().apply {
                                this.appID = finalAppId
                                this.appSign = finalEngineAppSign
                                this.scenario = targetScenario
                                this.application = app
                            }

                            val created = ZegoExpressEngine.createEngine(profile, createZegoEventHandler())
                            zegoEngine = created
                            initializedForWatchParty = forWatchParty
                            initializedForVideo = forVideoCall
                            if (created != null) {
                                activeEngineAppId = finalAppId
                                activeEngineAppSign = finalEngineAppSign
                                val initAudioMode = preferredCommunicationAudioDeviceMode()
                                try {
                                    created.setAudioDeviceMode(initAudioMode)
                                    currentAudioDeviceMode = initAudioMode
                                } catch (amErr: Throwable) {
                                    Log.w(TAG, "[ZEGO-AUDIO] initial setAudioDeviceMode warning: ${amErr.message}")
                                }
                                isInitialized.set(true)
                                syncDiagnosticStates("Zego engine created (appId=$lastAppIdPrefix auth=$lastAppSignStatus)")
                            } else {
                                activeEngineAppId = 0L
                                activeEngineAppSign = ""
                                isInitialized.set(false)
                                lastLoginResultText = "ENGINE_CREATE_NULL"
                                lastLoginErrorCode = -1
                                syncDiagnosticStates("createEngine returned null (appId=$lastAppIdPrefix)")
                                pushTelemetry(forceImmediate = true)
                            }
                            Log.d(
                                TAG,
                                "[ZEGO-INIT] initialized=${isInitialized.get()} appId=$finalAppId authMode=$activeZegoAuthMode tokenMode=$useTokenOnlyEngine watchParty=$forWatchParty"
                            )
                            dispatchInitCallbacks(isInitialized.get())
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] Failed to initialize Zego engine: ${e.message}", e)
                    isInitialized.set(false)
                    lastLoginResultText = "INIT_EXCEPTION"
                    lastLoginErrorCode = -1
                    syncDiagnosticStates("initEngine exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                    dispatchInitCallbacks(false)
                }
            }

            runOnMain {
                val credentialsDiffer = zegoEngine != null &&
                    (activeEngineAppId != finalAppId || activeEngineAppSign != finalEngineAppSign)
                val modeDiffers = zegoEngine != null &&
                    initializedForWatchParty != null &&
                    initializedForWatchParty != forWatchParty
                val mustRecreateNow = zegoEngine != null &&
                    (forceRecreate || credentialsDiffer || modeDiffers) &&
                    loggedInRoomId.isEmpty() &&
                    !isPublishing.get() &&
                    remoteUserStreams.isEmpty()

                if (mustRecreateNow) {
                    Log.d(TAG, "[ZEGO-INIT] Recreating Zego engine (force=$forceRecreate credsDiff=$credentialsDiffer modeDiff=$modeDiffers)")
                    try {
                        ZegoExpressEngine.destroyEngine(null)
                    } catch (_: Throwable) {}
                    zegoEngine = null
                    isInitialized.set(false)
                    activeEngineAppId = 0L
                    activeEngineAppSign = ""
                    currentAudioDeviceMode = null
                    initializedForWatchParty = null
                    activePlayingStreams.clear()
                    playingStreamHasCanvas.clear()
                    playingStreamViewIds.clear()
                    syncDiagnosticStates("Recreating Zego engine (appId=$lastAppIdPrefix auth=$lastAppSignStatus)")
                    mainHandler.postDelayed({ performCreate() }, 500L)
                } else {
                    performCreate()
                }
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
                Log.d(TAG, "[ZEGO-ROOM] RoomStateChanged: room=$roomID reason=$reason err=$errorCode")
                runOnMain {
                    try {
                        lastLoginResultText = "${reason?.name ?: "UNKNOWN"}"
                        lastLoginErrorCode = errorCode

                        if (errorCode == 0 && (reason == ZegoRoomStateChangedReason.LOGINED || reason == ZegoRoomStateChangedReason.RECONNECTED)) {
                            val joinedRoom = (roomID ?: currentRoomId).trim()
                            if (currentRoomId.isEmpty() || joinedRoom != currentRoomId) {
                                Log.w(TAG, "[ZEGO-ROOM] Ignoring LOGINED callback for stale room=$joinedRoom (current=$currentRoomId)")
                                syncDiagnosticStates("Ignored stale room callback ($joinedRoom != $currentRoomId)")
                                return@runOnMain
                            }
                            loggedInRoomId = joinedRoom
                            activeZegoLoginTargetRoomId = joinedRoom
                            roomLoginState = RoomLoginState.LOGGED_IN
                            loginRetryCount = 0
                            syncDiagnosticStates("Room $reason room=$joinedRoom")

                            val engine = zegoEngine
                            if (engine != null) {
                                // Enforce speaker route immediately after Zego login succeeds
                                val speakerRoute = if (isWatchPartyMode) true else isSpeakerOn.get()
                                isSpeakerOn.set(speakerRoute)
                                try {
                                    engine.setAudioRouteToSpeaker(speakerRoute)
                                } catch (_: Throwable) {}
                                applyVoiceAudioSettings(engine, speakerRoute)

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
                                                    bindLocalPreviewSafe(engine, tv, isWatchParty = false)
                                                }
                                            } else {
                                                engine.enableCamera(false)
                                                engine.mutePublishStreamVideo(true)
                                                isPreviewActive = false
                                            }
                                            if (hasAudio || canPublishCam) {
                                                if (isPublishing.get()) {
                                                    try { engine.stopPublishingStream() } catch (_: Throwable) {}
                                                }
                                                engine.startPublishingStream(streamToPublish)
                                                isPublishing.set(true)
                                                Log.d(
                                                    TAG,
                                                    "[ZEGO-PUBLISH] LOGINED -> startPublishingStream($streamToPublish) audio=$hasAudio cam=$canPublishCam micMuted=${isMicMuted.get()}"
                                                )
                                            }
                                        } catch (pe: Throwable) {
                                            Log.e(TAG, "[ZEGO-ERROR] Post-login 1-to-1 stream publish error: ${pe.message}", pe)
                                        }
                                    }
                                }
                                // Re-bind any remote streams discovered before LOGINED completed
                                remoteUserStreams.forEach { (uidKey, sId) ->
                                    playRemoteStreamSafe(engine, sId, uidKey, forceRebind = true)
                                }
                            }
                            pushTelemetry(forceImmediate = true)
                            onCallConnected?.invoke()
                        } else if (reason == ZegoRoomStateChangedReason.LOGOUT || reason == ZegoRoomStateChangedReason.KICK_OUT) {
                            if (roomID == null || roomID.trim() == loggedInRoomId || roomID.trim() == currentRoomId) {
                                loggedInRoomId = ""
                                roomLoginState = RoomLoginState.IDLE
                                isPublishing.set(false)
                            }
                            val wasIntentional = isIntentionalLogout
                            isIntentionalLogout = false
                            if (!wasIntentional) {
                                pushTelemetry(forceImmediate = true)
                            }
                            if (!wasIntentional && !isWatchPartyMode && roomID != null && currentRoomId.isNotEmpty() && roomID.trim() == currentRoomId) {
                                onCallDisconnected?.invoke("تم إنهاء جلسة Zego")
                            }
                        } else if (errorCode != 0 && roomID?.trim() == currentRoomId && currentRoomId.isNotEmpty()) {
                            Log.e(TAG, "[ZEGO-ERROR] Room login failed error=$errorCode reason=$reason retry=$loginRetryCount")
                            roomLoginState = RoomLoginState.IDLE
                            pushTelemetry(forceImmediate = true)
                            if (errorCode == 1001005) {
                                val retryRoom = currentRoomId
                                val retryUid = currentSafeUserId
                                val retryName = currentDisplayName.ifBlank { retryUid }
                                val stealth = isStealthSession
                                val ctx = appContextRef
                                if (loginRetryCount < 2 && ctx != null && retryUid.isNotEmpty()) {
                                    loginRetryCount++
                                    syncDiagnosticStates("خطأ مصادقة 1001005 — فحص مفاتيح Zego والتوكن (محاولة $loginRetryCount)")
                                    zegoNetworkExecutor.execute {
                                        val auth = CloudflareClient.fetchZegoAuthSync(ctx, retryUid, retryRoom, forceFresh = true, timeoutMs = 2500L)
                                        val hadAppSign = activeEngineAppSign.isNotEmpty()
                                        if (hadAppSign && auth.token.isNotEmpty()) {
                                            forceTokenOnlyEngine = true
                                        } else if (!hadAppSign && auth.appSign.isNotEmpty() && !auth.preferToken) {
                                            forceTokenOnlyEngine = false
                                        }
                                        activeZegoToken = auth.token
                                        activeZegoAuthMode = auth.authMode
                                        serverHasTokenSecret = auth.hasServerSecret

                                        val canTryBuiltInFallbackSign = !forceTokenOnlyEngine &&
                                            auth.token.isEmpty() &&
                                            overrideFallbackAppSign.isEmpty() &&
                                            activeEngineAppSign.isNotEmpty() &&
                                            activeEngineAppSign != DEFAULT_APP_SIGN
                                        if (canTryBuiltInFallbackSign) {
                                            overrideFallbackAppSign = DEFAULT_APP_SIGN
                                        }

                                        val shouldRecreate = canTryBuiltInFallbackSign ||
                                            (forceTokenOnlyEngine && hadAppSign && auth.token.isNotEmpty()) ||
                                            (!forceTokenOnlyEngine && !hadAppSign && auth.appSign.isNotEmpty()) ||
                                            (auth.appId > 0L && auth.appId != activeEngineAppId) ||
                                            (!forceTokenOnlyEngine && auth.appSign.isNotEmpty() && auth.appSign != activeEngineAppSign)

                                        if (shouldRecreate) {
                                            initEngine(ctx, forWatchParty = isWatchPartyMode, forVideoCall = isCurrentCallVideoMode, forceRecreate = true) { ok ->
                                                if (ok) {
                                                    runOnMain {
                                                        val eg = zegoEngine ?: return@runOnMain
                                                        if (currentRoomId == retryRoom && roomLoginState == RoomLoginState.IDLE) {
                                                            try {
                                                                roomLoginState = RoomLoginState.LOGGING_IN
                                                                eg.loginRoom(retryRoom, ZegoUser(retryUid, retryName), buildZegoRoomConfig(stealth))
                                                                syncDiagnosticStates("Retried loginRoom with updated Zego auth ($lastAppSignStatus)")
                                                            } catch (re: Throwable) {
                                                                roomLoginState = RoomLoginState.IDLE
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        } else if (auth.token.isNotEmpty()) {
                                            runOnMain {
                                                val eg = zegoEngine ?: return@runOnMain
                                                if (currentRoomId == retryRoom && roomLoginState == RoomLoginState.IDLE) {
                                                    try {
                                                        roomLoginState = RoomLoginState.LOGGING_IN
                                                        eg.loginRoom(retryRoom, ZegoUser(retryUid, retryName), buildZegoRoomConfig(stealth))
                                                    } catch (_: Throwable) {
                                                        roomLoginState = RoomLoginState.IDLE
                                                    }
                                                }
                                            }
                                        } else {
                                            syncDiagnosticStates("فشل المصادقة 1001005: تأكد من AppSign أو أضف ServerSecret في لوحة الأدمن")
                                        }
                                    }
                                } else {
                                    syncDiagnosticStates("فشل المصادقة 1001005: تأكد من AppID/AppSign أو ServerSecret في لوحة الأدمن")
                                }
                            } else if (loginRetryCount < 3) {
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
                                            eg.loginRoom(retryRoom, ZegoUser(retryUid, retryName), buildZegoRoomConfig(stealth))
                                        } catch (re: Throwable) {
                                            Log.e(TAG, "[ZEGO-ERROR] Room retry login threw: ${re.message}")
                                            roomLoginState = RoomLoginState.IDLE
                                        }
                                    }
                                }, 900L * loginRetryCount)
                            }
                        } else {
                            pushTelemetry(forceImmediate = false)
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
                lastPublishStateText = state?.name ?: "UNKNOWN"
                lastPublishErrorCode = errorCode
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
                pushTelemetry(forceImmediate = errorCode != 0 || state == ZegoPublisherState.PUBLISHING)
            }

            override fun onPlayerStateUpdate(
                streamID: String?,
                state: ZegoPlayerState?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                lastPlayStateText = state?.name ?: "UNKNOWN"
                lastPlayErrorCode = errorCode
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
                            eg.setAudioRouteToSpeaker(if (isWatchPartyMode) true else isSpeakerOn.get())
                        } catch (_: Throwable) {}
                    }
                } else if (errorCode != 0 && streamID != null && currentRoomId.isNotEmpty()) {
                    val uid = remoteStreamToUser[streamID]
                    if (uid != null && findRemoteStreamIdForUser(uid) == streamID) {
                        mainHandler.postDelayed({
                            val eg = zegoEngine ?: return@postDelayed
                            if (findRemoteStreamIdForUser(uid) == streamID && loggedInRoomId == currentRoomId) {
                                playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                            }
                        }, 900L)
                    }
                }
                pushTelemetry(forceImmediate = errorCode != 0 || state == ZegoPlayerState.PLAYING)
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
                        val alphaUid = normalizeAlphaKey(uid)
                        remoteCameraOpenKeys[uid] = camOpen
                        remoteCameraOpenKeys[alphaUid] = camOpen
                        if (!camOpen) {
                            remoteVideoReadyKeys[uid] = false
                            remoteVideoReadyKeys[alphaUid] = false
                            remoteVideoReadyStreams.remove(streamID)
                            remoteVideoResolutions.remove(streamID)
                            lastVideoResolutionText = "0x0"
                        } else {
                            zegoEngine?.let { eg ->
                                eg.muteAllPlayStreamVideo(false)
                                eg.mutePlayStreamVideo(streamID, false)
                                playRemoteStreamSafe(eg, streamID, uid, forceRebind = true)
                            }
                        }
                        bumpWatchPartyRevision()
                    }
                    pushTelemetry(forceImmediate = true)
                    if (uid.isNotBlank()) {
                        try { onRemoteCameraStreamChanged?.invoke(uid, camOpen) } catch (_: Throwable) {}
                    }
                }
            }

            override fun onPlayerVideoSizeChanged(streamID: String?, width: Int, height: Int) {
                if (streamID.isNullOrBlank() || streamID == pendingPublishStreamId) return
                val hasVideoFrames = width > 0 && height > 0
                val resText = "${width}x${height}"
                Log.d(TAG, "[ZEGO-PLAY] PlayerVideoSizeChanged: stream=$streamID $resText watchParty=$isWatchPartyMode")
                runOnMain {
                    if (hasVideoFrames) {
                        remoteVideoResolutions[streamID] = resText
                        lastVideoResolutionText = resText
                    } else {
                        remoteVideoResolutions.remove(streamID)
                    }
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
                        val alphaUid = normalizeAlphaKey(uid)
                        if (hasVideoFrames) {
                            remoteVideoReadyStreams.add(streamID)
                            if (uid.isNotBlank()) {
                                remoteCameraOpenKeys[uid] = true
                                remoteCameraOpenKeys[alphaUid] = true
                                remoteVideoReadyKeys[uid] = true
                                remoteVideoReadyKeys[alphaUid] = true
                                val attachedView = watchPartyRemoteViews[uid] ?: watchPartyRemoteViews[alphaUid]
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
                                remoteVideoReadyKeys[alphaUid] = false
                            }
                        }
                        bumpWatchPartyRevision()
                    }
                    pushTelemetry(forceImmediate = hasVideoFrames)
                }
            }

            override fun onRoomStreamUpdate(
                roomID: String?,
                updateType: ZegoUpdateType?,
                streamList: ArrayList<ZegoStream>?,
                extendedData: JSONObject?
            ) {
                if (streamList == null) return
                if (roomID != null && currentRoomId.isNotEmpty() && roomID.trim() != currentRoomId) {
                    Log.w(TAG, "[ZEGO-PLAY] Ignored stream update for room=$roomID (current=$currentRoomId)")
                    syncDiagnosticStates("Ignored streamUpdate room='$roomID' != '$currentRoomId'")
                    return
                }
                val snapshot = streamList.toList()
                runOnMain {
                    for (stream in snapshot) {
                        val streamId = stream?.streamID ?: continue
                        val remoteUserId = stream.user?.userID?.trim() ?: continue
                        if (streamId == pendingPublishStreamId || remoteUserId == currentSafeUserId) {
                            continue
                        }
                        val rawKey = normalizeKey(remoteUserId)
                        val alphaKey = normalizeAlphaKey(remoteUserId)
                        if (updateType == ZegoUpdateType.ADD) {
                            Log.d(TAG, "[ZEGO-PLAY] Remote Zego stream ADD: streamId=$streamId remoteUserId=$remoteUserId")
                            activeRemoteStreamId = streamId
                            remoteUserStreams[rawKey] = streamId
                            if (alphaKey != rawKey) {
                                remoteUserStreams[alphaKey] = streamId
                            }
                            remoteStreamToUser[streamId] = rawKey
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
                            pushTelemetry(forceImmediate = true)
                            try { onRemoteStreamActiveChanged?.invoke(true) } catch (_: Throwable) {}
                            try { onRemoteCameraStreamChanged?.invoke(remoteUserId, true) } catch (_: Throwable) {}
                            try { onRemoteUserJoined?.invoke(remoteUserId) } catch (_: Throwable) {}
                        } else if (updateType == ZegoUpdateType.DELETE) {
                            Log.d(TAG, "[ZEGO-PLAY] Remote Zego stream DELETE: streamId=$streamId remoteUserId=$remoteUserId")
                            remoteUserStreams.remove(rawKey)
                            remoteUserStreams.remove(alphaKey)
                            remoteStreamToUser.remove(streamId)
                            watchPartyBoundStreams.remove(rawKey)
                            watchPartyBoundStreams.remove(alphaKey)
                            playingStreamHasCanvas.remove(streamId)
                            playingStreamViewIds.remove(streamId)
                            activePlayingStreams.remove(streamId)
                            remoteCameraOpenKeys.remove(rawKey)
                            remoteCameraOpenKeys.remove(alphaKey)
                            remoteVideoReadyKeys.remove(rawKey)
                            remoteVideoReadyKeys.remove(alphaKey)
                            remoteVideoReadyStreams.remove(streamId)
                            remoteVideoResolutions.remove(streamId)
                            if (remoteVideoResolutions.isEmpty()) {
                                lastVideoResolutionText = "0x0"
                            }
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
                            pushTelemetry(forceImmediate = true)
                            try { onRemoteStreamActiveChanged?.invoke(activeRemoteStreamId != null) } catch (_: Throwable) {}
                            try { onRemoteCameraStreamChanged?.invoke(remoteUserId, false) } catch (_: Throwable) {}
                            try { onRemoteUserLeft?.invoke(remoteUserId) } catch (_: Throwable) {}
                        }
                    }
                }
            }
        }
    }

    private fun switchOutOfCurrentRoomIfNeeded(engine: ZegoExpressEngine, targetRoomId: String) {
        val roomToLeave = loggedInRoomId.ifEmpty { activeZegoLoginTargetRoomId }
        if (roomToLeave.isNotEmpty() && roomToLeave != targetRoomId) {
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
            remoteVideoResolutions.clear()
            activeRemoteStreamId = null
            loggedInRoomId = ""
            activeZegoLoginTargetRoomId = ""
            roomLoginState = RoomLoginState.IDLE
            lastLoginResultText = "SWITCHING_ROOM"
            lastLoginErrorCode = 0
            lastPublishStateText = "NO_PUBLISH"
            lastPublishErrorCode = 0
            lastPlayStateText = "NO_PLAY"
            lastPlayErrorCode = 0
            lastVideoResolutionText = "0x0"
            bumpWatchPartyRevision()
            syncDiagnosticStates("Switched out of old room=$roomToLeave -> $targetRoomId")
        }
    }

    private fun syncWatchPartyPublishingOnMain(engine: ZegoExpressEngine) {
        if (!isWatchPartyMode) {
            lastPublishStateText = "NOT_WATCH_PARTY"
            syncDiagnosticStates("syncWatchPartyPublishingOnMain skipped: isWatchPartyMode=false")
            pushTelemetry(forceImmediate = true)
            return
        }
        if (isStealthSession) {
            lastPublishStateText = "STEALTH_SILENT"
            syncDiagnosticStates("syncWatchPartyPublishingOnMain skipped: stealth session")
            return
        }
        if (loggedInRoomId.isEmpty() || loggedInRoomId != currentRoomId) {
            lastPublishStateText = "WAITING_LOGIN"
            Log.d(
                TAG,
                "[ZEGO-PUBLISH] Watch-Party sync deferred until loginRoom completes: loginState=$roomLoginState loggedIn=$loggedInRoomId target=$currentRoomId"
            )
            syncDiagnosticStates("Publish waiting for LOGINED (state=$roomLoginState loggedIn='$loggedInRoomId')")
            pushTelemetry(forceImmediate = true)
            return
        }

        val hasAudioPerm = hasRecordAudioPermission(appContextRef)
        val hasCamPerm = hasCameraPermission(appContextRef)
        val wantAudio = isWatchPartyAudioOn.get() && hasAudioPerm
        val wantCam = isWatchPartyCameraOn.get() && hasCamPerm

        val streamId = pendingPublishStreamId ?: buildStreamId(currentRoomId, currentSafeUserId)
        pendingPublishRoomId = currentRoomId
        pendingPublishStreamId = streamId

        if (isWatchPartyAudioOn.get() && !hasAudioPerm) {
            lastPublishStateText = "PERM_DENIED_MIC"
            lastPublishErrorCode = -2
            syncDiagnosticStates("Mic publish blocked: RECORD_AUDIO permission DENIED")
            pushTelemetry(forceImmediate = true)
            return
        }

        try {
            applyVoiceAudioSettings(engine, speaker = isSpeakerOn.get())
            if (wantAudio || wantCam) {
                if (wantAudio && hasAudioPerm) {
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
                    lastPublishStateText = "PUBLISH_REQUESTING"
                    engine.startPublishingStream(streamId)
                    isPublishing.set(true)
                } else {
                    lastPublishStateText = "PUBLISHING"
                }
                Log.d(
                    TAG,
                    "[ZEGO-PUBLISH] Watch-Party ACTIVE: streamId=$streamId wantAudio=$wantAudio wantCam=$wantCam (audioPerm=$hasAudioPerm camPerm=$hasCamPerm)"
                )
                syncDiagnosticStates("Publishing active stream=$streamId audio=$wantAudio cam=$wantCam")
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
                lastPublishStateText = "NO_PUBLISH"
                Log.d(TAG, "[ZEGO-PUBLISH] Watch-Party STOPPED streamId=$streamId")
                syncDiagnosticStates("Publishing stopped cleanly")
            }
            pushTelemetry(forceImmediate = true)
        } catch (e: Throwable) {
            Log.e(TAG, "[ZEGO-ERROR] syncWatchPartyPublishingOnMain failed: ${e.message}", e)
            lastPublishStateText = "PUBLISH_EXCEPTION"
            lastPublishErrorCode = -1
            syncDiagnosticStates("syncWatchPartyPublishingOnMain exception: ${e.message}")
            pushTelemetry(forceImmediate = true)
        }
    }

    /**
     * Join Watch Party room using exact trimmed roomID/userID and ZegoAudioDeviceMode.COMMUNICATION.
     */
    fun joinWatchParty(
        context: Context,
        roomId: String,
        userId: String,
        userName: String,
        onConnected: (() -> Unit)? = null,
        isStealthMode: Boolean = false,
        roomType: String = "watch_party"
    ) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        resolveConfigKeysSnapshot(appCtx)

        val cleanRoomId = roomId.trim()
        val cleanUserId = resolveUnifiedUserId(appCtx, userId, isStealthMode)
        val cleanUserName = if (isStealthMode) "stealth" else userName.trim().ifEmpty { cleanUserId }

        if (cleanRoomId.isEmpty()) {
            Log.e(TAG, "[ZEGO-ERROR] joinWatchParty aborted: roomId is empty")
            lastLoginResultText = "EMPTY_ROOM_ID"
            lastLoginErrorCode = -3
            syncDiagnosticStates("joinWatchParty aborted: empty roomId")
            ZegoTelemetryReporter.report(
                context = appCtx,
                userId = cleanUserId,
                userName = cleanUserName,
                roomId = "",
                roomType = roomType,
                zegoConfigStatus = lastZegoConfigStatus,
                loginResult = lastLoginResultText,
                loginErrorCode = lastLoginErrorCode,
                publishStatus = "JOIN_ABORTED_EMPTY_ROOM",
                publishErrorCode = lastPublishErrorCode,
                playStatus = lastPlayStateText,
                playErrorCode = lastPlayErrorCode,
                forceImmediate = true
            )
            return
        }

        val isNewRoomAtEntry = lastWatchPartyRoomInit != cleanRoomId
        if (isNewRoomAtEntry || isStealthMode) {
            isWatchPartyAudioOn.set(false)
            isWatchPartyCameraOn.set(false)
            pendingMicUnmute = false
            isMicMuted.set(true)
            isCameraOn.set(false)
        }

        // Assign room/user telemetry targets IMMEDIATELY BEFORE initEngine so failures never drop logs
        activeRoomType = roomType.trim().ifEmpty { "watch_party" }
        onCallConnected = onConnected
        isWatchPartyMode = true
        isStealthSession = isStealthMode
        currentRoomId = cleanRoomId
        currentSafeUserId = cleanUserId
        currentDisplayName = cleanUserName
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserId)
        if (loggedInRoomId != cleanRoomId && activeZegoLoginTargetRoomId != cleanRoomId) {
            roomLoginState = RoomLoginState.IDLE
            lastLoginResultText = "INITIALIZING"
            lastLoginErrorCode = 0
        }
        syncDiagnosticStates("joinWatchParty initializing room=$cleanRoomId")
        pushTelemetry(forceImmediate = true)

        RealVoipEngine.ensureWatchPartyAudioReady(appCtx, true)

        initEngine(appCtx, forWatchParty = true, forVideoCall = false) { success ->
            if (!success || zegoEngine == null) {
                Log.e(TAG, "[ZEGO-ERROR] joinWatchParty aborted: Zego init failed")
                lastLoginResultText = "INIT_FAILED"
                lastLoginErrorCode = -1
                syncDiagnosticStates("joinWatchParty INIT_FAILED (engine=${zegoEngine != null})")
                pushTelemetry(forceImmediate = true)
                return@initEngine
            }
            runOnMain {
                try {
                    val engine = zegoEngine ?: run {
                        lastLoginResultText = "ENGINE_NULL"
                        lastLoginErrorCode = -1
                        syncDiagnosticStates("joinWatchParty main: zegoEngine null")
                        pushTelemetry(forceImmediate = true)
                        return@runOnMain
                    }

                    switchOutOfCurrentRoomIfNeeded(engine, cleanRoomId)

                    lastWatchPartyRoomInit = cleanRoomId
                    isWatchPartyMode = true
                    isStealthSession = isStealthMode
                    currentSafeUserId = cleanUserId
                    currentDisplayName = cleanUserName
                    pendingPublishRoomId = cleanRoomId
                    pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserId)

                    val alreadyJoiningOrJoined = activeZegoLoginTargetRoomId == cleanRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentRoomId = cleanRoomId
                    isSpeakerOn.set(true)

                    ensureCommunicationAudioDeviceMode(engine)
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
                        activeZegoLoginTargetRoomId = cleanRoomId
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "LOGGING_IN"
                        lastLoginErrorCode = 0
                        val user = ZegoUser(cleanUserId, cleanUserName)
                        val roomConfig = buildZegoRoomConfig(isStealthMode)
                        engine.loginRoom(cleanRoomId, user, roomConfig)
                        Log.d(TAG, "[ZEGO-ROOM] joinWatchParty loginRoom(room=$cleanRoomId, uid=$cleanUserId, type=$activeRoomType, stealth=$isStealthMode)")
                        syncDiagnosticStates("loginRoom($cleanRoomId) called")
                        pushTelemetry(forceImmediate = true)
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(engine)
                        onConnected?.invoke()
                    } else {
                        syncDiagnosticStates("joinWatchParty waiting existing LOGGING_IN ($cleanRoomId)")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] joinWatchParty error: ${e.message}", e)
                    lastLoginResultText = "JOIN_EXCEPTION"
                    lastLoginErrorCode = -1
                    syncDiagnosticStates("joinWatchParty exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }
    }

    /**
     * Start publishing Walkie-Talkie microphone audio in a Watch-Party room.
     * Guaranteed to start publishing only after loginRoom succeeds.
     */
    fun startPublishingAudio(context: Context? = null, roomId: String, userId: String) {
        val appCtx = context?.applicationContext ?: context ?: appContextRef
        if (appCtx != null) {
            appContextRef = appCtx
            resolveConfigKeysSnapshot(appCtx)
            RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        }

        val cleanRoomId = roomId.trim()
        val cleanUserId = if (appCtx != null) {
            resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        } else {
            userId.trim().ifEmpty { currentSafeUserId }
        }
        val streamId = buildStreamId(cleanRoomId.ifEmpty { "empty_room" }, cleanUserId)

        if (cleanRoomId.isEmpty()) {
            Log.e(TAG, "[ZEGO-ERROR] startPublishingAudio aborted: roomId is empty")
            lastPublishStateText = "EMPTY_ROOM_ID"
            lastPublishErrorCode = -3
            syncDiagnosticStates("startPublishingAudio aborted: empty roomId")
            pushTelemetry(forceImmediate = true)
            return
        }

        // Assign room/user/stream state BEFORE permission guard so failures are always tracked & uploaded
        isWatchPartyMode = true
        isStealthSession = false
        if (currentRoomId.isEmpty()) currentRoomId = cleanRoomId
        currentSafeUserId = cleanUserId
        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = streamId

        if (!hasRecordAudioPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] startPublishingAudio blocked: RECORD_AUDIO not granted!")
            lastPublishStateText = "PERM_DENIED_MIC"
            lastPublishErrorCode = -2
            isMicMuted.set(true)
            syncDiagnosticStates("startPublishingAudio blocked: RECORD_AUDIO denied")
            pushTelemetry(forceImmediate = true)
            return
        }

        lastWatchPartyRoomInit = cleanRoomId
        isWatchPartyAudioOn.set(true)
        pendingMicUnmute = true
        isMicMuted.set(false)
        lastPublishStateText = "STARTING_AUDIO"
        syncDiagnosticStates("startPublishingAudio requested stream=$streamId")
        pushTelemetry(forceImmediate = true)

        val startBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: run {
                        lastPublishStateText = "ENGINE_NULL"
                        lastPublishErrorCode = -1
                        syncDiagnosticStates("startPublishingAudio: zegoEngine null")
                        pushTelemetry(forceImmediate = true)
                        return@runOnMain
                    }
                    if (!hasRecordAudioPermission(appContextRef)) {
                        lastPublishStateText = "PERM_DENIED_MIC"
                        lastPublishErrorCode = -2
                        syncDiagnosticStates("startPublishingAudio main: RECORD_AUDIO denied")
                        pushTelemetry(forceImmediate = true)
                        return@runOnMain
                    }
                    switchOutOfCurrentRoomIfNeeded(eg, cleanRoomId)
                    ensureCommunicationAudioDeviceMode(eg)

                    if (activeZegoLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = cleanRoomId
                        activeZegoLoginTargetRoomId = cleanRoomId
                        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "LOGGING_IN"
                        lastPublishStateText = "WAITING_LOGIN"
                        eg.loginRoom(
                            cleanRoomId,
                            ZegoUser(cleanUserId, currentDisplayName),
                            buildZegoRoomConfig(false)
                        )
                        Log.d(TAG, "[ZEGO-ROOM] startPublishingAudio triggered loginRoom($cleanRoomId, uid=$cleanUserId)")
                        syncDiagnosticStates("startPublishingAudio -> loginRoom($cleanRoomId)")
                        pushTelemetry(forceImmediate = true)
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && loggedInRoomId == cleanRoomId) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        lastPublishStateText = "WAITING_LOGIN"
                        Log.d(TAG, "[ZEGO-PUBLISH] startPublishingAudio queued while LOGGING_IN ($cleanRoomId)")
                        syncDiagnosticStates("startPublishingAudio queued while LOGGING_IN")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] startPublishingAudio error: ${e.message}", e)
                    lastPublishStateText = "PUBLISH_EXCEPTION"
                    lastPublishErrorCode = -1
                    syncDiagnosticStates("startPublishingAudio exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }

        if ((zegoEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) && appCtx != null) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && zegoEngine != null) {
                    if (isWatchPartyAudioOn.get()) {
                        startBlock()
                    } else {
                        syncDiagnosticStates("startPublishingAudio cancelled before init finished")
                    }
                } else {
                    lastLoginResultText = "INIT_FAILED"
                    lastLoginErrorCode = -1
                    lastPublishStateText = "INIT_FAILED"
                    syncDiagnosticStates("startPublishingAudio initEngine failed")
                    pushTelemetry(forceImmediate = true)
                }
            }
        } else if (zegoEngine == null) {
            lastPublishStateText = "NO_CONTEXT_FOR_INIT"
            lastPublishErrorCode = -1
            syncDiagnosticStates("startPublishingAudio: zegoEngine null & appCtx null")
            pushTelemetry(forceImmediate = true)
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
                    pushTelemetry(forceImmediate = true)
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
        resolveConfigKeysSnapshot(appCtx)
        RealVoipEngine.ensureAudioCaptureStarted(appCtx)

        val cleanRoomId = roomId.trim()
        val cleanUserId = resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        val streamId = buildStreamId(cleanRoomId.ifEmpty { "empty_room" }, cleanUserId)

        if (cleanRoomId.isEmpty()) {
            lastPublishStateText = "EMPTY_ROOM_ID"
            lastPublishErrorCode = -3
            syncDiagnosticStates("startWatchPartyCamera aborted: empty roomId")
            pushTelemetry(forceImmediate = true)
            return
        }

        isWatchPartyMode = true
        isStealthSession = false
        if (currentRoomId.isEmpty()) currentRoomId = cleanRoomId
        currentSafeUserId = cleanUserId
        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = streamId

        if (!hasCameraPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] startWatchPartyCamera blocked: CAMERA permission not granted!")
            lastPublishStateText = "PERM_DENIED_CAM"
            lastPublishErrorCode = -2
            syncDiagnosticStates("startWatchPartyCamera blocked: CAMERA denied")
            pushTelemetry(forceImmediate = true)
            return
        }

        lastWatchPartyRoomInit = cleanRoomId
        isFrontCamera.set(isFront)
        isWatchPartyCameraOn.set(true)
        isCameraOn.set(true)
        syncDiagnosticStates("startWatchPartyCamera -> room=$cleanRoomId")
        pushTelemetry(forceImmediate = true)

        val startCamBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: run {
                        lastPublishStateText = "ENGINE_NULL"
                        syncDiagnosticStates("startWatchPartyCamera: zegoEngine null")
                        pushTelemetry(forceImmediate = true)
                        return@runOnMain
                    }
                    if (!hasCameraPermission(appContextRef)) {
                        lastPublishStateText = "PERM_DENIED_CAM"
                        syncDiagnosticStates("startWatchPartyCamera main: CAMERA denied")
                        pushTelemetry(forceImmediate = true)
                        return@runOnMain
                    }
                    switchOutOfCurrentRoomIfNeeded(eg, cleanRoomId)
                    ensureCommunicationAudioDeviceMode(eg)

                    if (activeZegoLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = cleanRoomId
                        activeZegoLoginTargetRoomId = cleanRoomId
                        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "LOGGING_IN"
                        eg.loginRoom(
                            cleanRoomId,
                            ZegoUser(cleanUserId, currentDisplayName),
                            buildZegoRoomConfig(false)
                        )
                        Log.d(TAG, "[ZEGO-ROOM] startWatchPartyCamera triggered loginRoom($cleanRoomId, uid=$cleanUserId)")
                        syncDiagnosticStates("startWatchPartyCamera -> loginRoom($cleanRoomId)")
                        pushTelemetry(forceImmediate = true)
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && loggedInRoomId == cleanRoomId) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        Log.d(TAG, "[ZEGO-PUBLISH] startWatchPartyCamera queued while LOGGING_IN ($cleanRoomId)")
                        syncDiagnosticStates("startWatchPartyCamera queued while LOGGING_IN")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[ZEGO-ERROR] startWatchPartyCamera error: ${e.message}", e)
                    syncDiagnosticStates("startWatchPartyCamera error: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }

        if (zegoEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && zegoEngine != null && isWatchPartyCameraOn.get()) {
                    startCamBlock()
                } else if (!ok) {
                    lastLoginResultText = "INIT_FAILED"
                    syncDiagnosticStates("startWatchPartyCamera initEngine failed")
                    pushTelemetry(forceImmediate = true)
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
            pushTelemetry(forceImmediate = true)
            return
        }
        RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        val cleanRoomId = roomId.trim()
        val cleanUserId = resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        val streamId = buildStreamId(cleanRoomId, cleanUserId)

        currentSafeUserId = cleanUserId
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = streamId
        pendingMicUnmute = !muted
        isMicMuted.set(muted)

        val resumeBlock = {
            runOnMain {
                try {
                    val eg = zegoEngine ?: return@runOnMain
                    if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                    if (activeZegoLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        ensureCommunicationAudioDeviceMode(eg)
                        currentRoomId = cleanRoomId
                        activeZegoLoginTargetRoomId = cleanRoomId
                        loggedInRoomId = ""
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "LOGGING_IN"
                        eg.loginRoom(
                            cleanRoomId,
                            ZegoUser(cleanUserId, currentDisplayName.ifBlank { cleanUserId }),
                            buildZegoRoomConfig(false)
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
                        pushTelemetry(forceImmediate = true)
                        Log.d(TAG, "[ZEGO-PUBLISH] Resumed 1-to-1 audio stream=$streamId after permission grant (muted=$muted)")
                    } else {
                        Log.d(TAG, "[ZEGO-PUBLISH] 1-to-1 permission grant queued while LOGGING_IN ($cleanRoomId)")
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
        resolveConfigKeysSnapshot(appCtx)
        val cleanRoomId = roomId.trim()
        val cleanUserIdEarly = resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        val cleanUserNameEarly = userName.trim().ifEmpty { cleanUserIdEarly }
        activeRoomType = "call"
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

        currentRoomId = cleanRoomId
        currentSafeUserId = cleanUserIdEarly
        currentDisplayName = cleanUserNameEarly
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserIdEarly)
        if (loggedInRoomId != cleanRoomId && activeZegoLoginTargetRoomId != cleanRoomId) {
            roomLoginState = RoomLoginState.IDLE
            lastLoginResultText = "INITIALIZING"
        }
        syncDiagnosticStates("startCall initializing room=$cleanRoomId")
        pushTelemetry(forceImmediate = true)

        initEngine(appCtx, forWatchParty = false, forVideoCall = isVideo) { success ->
            if (!success || zegoEngine == null) {
                Log.e(TAG, "[ZEGO-ERROR] startCall failed: Zego init unsuccessful")
                lastLoginResultText = "INIT_FAILED"
                lastLoginErrorCode = -1
                syncDiagnosticStates("startCall INIT_FAILED")
                pushTelemetry(forceImmediate = true)
                onError?.invoke("تعذر الاتصال بخوادم Zego للمكالمات")
                return@initEngine
            }

            runOnMain {
                try {
                    val engine = zegoEngine ?: return@runOnMain
                    val cleanUserId = cleanUserIdEarly
                    val cleanUserName = cleanUserNameEarly

                    switchOutOfCurrentRoomIfNeeded(engine, cleanRoomId)

                    val alreadyInOrJoining = activeZegoLoginTargetRoomId == cleanRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentSafeUserId = cleanUserId
                    currentDisplayName = cleanUserName
                    currentRoomId = cleanRoomId

                    val hasAudioPerm = hasRecordAudioPermission(appCtx)
                    val hasCameraPerm = hasCameraPermission(appCtx)

                    ensureCommunicationAudioDeviceMode(engine)
                    applyVoiceAudioSettings(engine, isSpeakerOn.get())

                    val streamId = buildStreamId(cleanRoomId, cleanUserId)
                    pendingPublishRoomId = cleanRoomId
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
                        activeZegoLoginTargetRoomId = cleanRoomId
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "LOGGING_IN"
                        lastLoginErrorCode = 0
                        val user = ZegoUser(cleanUserId, cleanUserName)
                        val roomConfig = buildZegoRoomConfig(false)
                        engine.loginRoom(cleanRoomId, user, roomConfig)
                        syncDiagnosticStates("startCall -> loginRoom($cleanRoomId)")
                        pushTelemetry(forceImmediate = true)
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && (hasAudioPerm || (isVideo && hasCameraPerm))) {
                        try {
                            if (hasAudioPerm) {
                                engine.enableAudioCaptureDevice(true)
                                engine.setCaptureVolume(100)
                                engine.muteMicrophone(false)
                                engine.mutePublishStreamAudio(false)
                            }
                            engine.mutePublishStreamVideo(!(isVideo && hasCameraPerm))
                            if (!isPublishing.get()) {
                                engine.startPublishingStream(streamId)
                                isPublishing.set(true)
                            }
                            pushTelemetry(forceImmediate = true)
                            onConnected?.invoke()
                        } catch (pe: Throwable) {
                            Log.e(TAG, "[ZEGO-ERROR] startPublishingStream warning: ${pe.message}")
                        }
                    }

                    Log.d(
                        TAG,
                        "[ZEGO-ROOM] 1-to-1 call initiated: room=$cleanRoomId uid=$cleanUserId audioPerm=$hasAudioPerm camPerm=$hasCameraPerm isVideo=$isVideo outgoing=$isOutgoing"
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
                    pushTelemetry(forceImmediate = true)
                    Log.d(TAG, "[ZEGO-PUBLISH] setMicrophoneMute($muted) streamId=$sId publishing=${isPublishing.get()}")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] setMicrophoneMute error: ${e.message}")
            }
        }
    }

    /**
     * Enable / Disable speakerphone purely through Zego SDK (ZegoAudioDeviceMode.COMMUNICATION).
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
                pushTelemetry(forceImmediate = false)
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
                    pushTelemetry(forceImmediate = true)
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
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        if (muted) {
            if (rawKey.isNotEmpty()) mutedRemoteUsers.add(rawKey)
            if (alphaKey.isNotEmpty()) mutedRemoteUsers.add(alphaKey)
        } else {
            mutedRemoteUsers.remove(rawKey)
            mutedRemoteUsers.remove(alphaKey)
        }
        runOnMain {
            try {
                val engine = zegoEngine ?: return@runOnMain
                val streamId = findRemoteStreamIdForUser(userId)
                    ?: if (currentRoomId.isNotEmpty() && userId.isNotBlank()) buildStreamId(currentRoomId, userId.trim()) else null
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

        val resolvedParamRoom = roomId.trim()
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
        isSpeakerOn.set(true)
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
        remoteVideoResolutions.clear()
        watchPartyLocalView = null
        localVideoView = null
        remoteVideoView = null
        currentRoomId = ""
        loggedInRoomId = ""
        activeZegoLoginTargetRoomId = ""
        currentSafeUserId = ""
        currentDisplayName = ""
        overrideFallbackAppSign = ""
        roomLoginState = RoomLoginState.IDLE
        loginRetryCount = 0
        lastLoginResultText = "IDLE"
        lastLoginErrorCode = 0
        lastPublishStateText = "NO_PUBLISH"
        lastPublishErrorCode = 0
        lastPlayStateText = "NO_PLAY"
        lastPlayErrorCode = 0
        lastVideoResolutionText = "0x0"
        lastDiagnosticNote = ""
        bumpWatchPartyRevision()
        syncDiagnosticStates("Session ended")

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
                Log.d(TAG, "[ZEGO-ROOM] endCall cleaned up room=$targetRoom")
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] Error leaving Zego room: ${e.message}")
            }
        }
    }
}
