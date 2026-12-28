package com.almahala.netplay.network

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import io.agora.rtc2.ChannelMediaOptions
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import io.agora.rtc2.UserInfo
import io.agora.rtc2.audio.AudioTrackConfig
import io.agora.rtc2.video.CameraCapturerConfiguration
import io.agora.rtc2.video.VideoCanvas
import io.agora.rtc2.video.VideoEncoderConfiguration
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * ZegoCallManager: Unified Agora RTC Voice & Video Engine for Al-Mahalla 1-to-1 Calls
 * and Watch-Party Rooms (YouTube / Movies / TV Channels / M3U).
 *
 * Keeps the existing public Kotlin API intact across all screens while running on Agora RTC SDK 4.x
 * with AccessToken2 (Token007) authentication from the Cloudflare Worker.
 */
object ZegoCallManager {
    private const val TAG = "AgoraCallManager"
    private const val DEFAULT_AGORA_APP_ID = "f48f8efb4fdb44aca888db963279468f"
    private const val PREFS_NAME = "agora_cfg_cache"

    private enum class RoomLoginState { IDLE, LOGGING_IN, LOGGED_IN }

    private var agoraEngine: RtcEngine? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isInitialized = AtomicBoolean(false)
    private val isInitializing = AtomicBoolean(false)
    private val initLock = Any()
    private val pendingInitCallbacks = mutableListOf<(Boolean) -> Unit>()

    @Volatile private var currentRoomId: String = ""
    @Volatile private var loggedInRoomId: String = ""
    @Volatile private var activeLoginTargetRoomId: String = ""
    @Volatile private var activeRoomType: String = "watch_party"
    @Volatile private var roomLoginState: RoomLoginState = RoomLoginState.IDLE
    @Volatile private var currentSafeUserId: String = ""
    @Volatile private var currentDisplayName: String = ""
    @Volatile private var isWatchPartyMode: Boolean = false
    @Volatile private var initializedForWatchParty: Boolean? = null
    @Volatile private var initializedForVideo: Boolean? = null
    @Volatile private var lastWatchPartyRoomInit: String = ""
    @Volatile private var isStealthSession: Boolean = false
    @Volatile private var isIntentionalLogout: Boolean = false
    @Volatile private var loginRetryCount: Int = 0
    @Volatile private var sessionTokenId: Long = 0L
    private val pendingIntentionalLeaveChannels: MutableSet<String> = Collections.synchronizedSet(HashSet())

    // Watch-Party Custom Video Audio Track (for sharing decoded ExoPlayer video audio into channel)
    @Volatile private var customVideoAudioTrackId: Int = -1
    private val isVideoAudioBroadcastEnabled = AtomicBoolean(false)
    @Volatile private var lastCustomAudioSampleRate: Int = 44100
    @Volatile private var lastCustomAudioChannels: Int = 2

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

    // Live runtime Agora AppID & Token007 auth tracking
    @Volatile private var activeEngineAppId: String = ""
    @Volatile private var activeAgoraToken: String = ""
    @Volatile private var activeTokenChannelId: String = ""
    @Volatile private var activeTokenUserAccount: String = ""
    @Volatile private var activeAgoraAuthMode: String = "token007"
    @Volatile private var serverHasCertificate: Boolean = false
    @Volatile private var lastConfigFetchMs: Long = 0L
    private val rtcNetworkExecutor = Executors.newSingleThreadExecutor()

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
    @Volatile private var appliedCameraFront: Boolean = true
    private val ansEnabled = AtomicBoolean(true)
    private val aecEnabled = AtomicBoolean(true)
    private val agcEnabled = AtomicBoolean(true)

    private var appContextRef: Context? = null

    // Observable Compose state so UI rebinds immediately on room/stream/video changes
    var watchPartyStreamRevision by mutableIntStateOf(0)
        private set
    var isRemoteVideoEnabledState by mutableStateOf(false)
        private set

    // Smart Voice Isolation (Acoustic Echo & Media Leak Prevention)
    // 0 = OFF, 1 = SMART_DUCK (default: 18% media while mic open on loudspeaker), 2 = STRICT_MUTE (0% media while mic open on loudspeaker)
    const val VOICE_ISOLATION_OFF = 0
    const val VOICE_ISOLATION_SMART_DUCK = 1
    const val VOICE_ISOLATION_STRICT_MUTE = 2
    private const val KEY_VOICE_ISOLATION_MODE = "smart_voice_isolation_mode"
    private const val KEY_DUCK_LEVEL = "smart_voice_duck_level"

    var voiceIsolationModeState by mutableIntStateOf(VOICE_ISOLATION_SMART_DUCK)
        private set
    var isHeadsetConnectedState by mutableStateOf(false)
        private set
    var mediaDuckFactorState by mutableFloatStateOf(1.0f)
        private set
    private val mediaDuckListeners = Collections.newSetFromMap(ConcurrentHashMap<((Float) -> Unit), Boolean>())

    fun registerMediaDuckListener(listener: (Float) -> Unit) {
        mediaDuckListeners.add(listener)
        try { listener(mediaDuckFactorState) } catch (_: Throwable) {}
    }

    fun unregisterMediaDuckListener(listener: (Float) -> Unit) {
        mediaDuckListeners.remove(listener)
    }

    fun loadVoiceIsolationPref(context: Context) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getInt(KEY_VOICE_ISOLATION_MODE, VOICE_ISOLATION_SMART_DUCK).coerceIn(0, 2)
            voiceIsolationModeState = saved
            appContextRef = context.applicationContext
            refreshMediaDuckState(context.applicationContext)
        } catch (_: Throwable) {}
    }

    fun setVoiceIsolationMode(context: Context?, mode: Int) {
        val safeMode = mode.coerceIn(0, 2)
        voiceIsolationModeState = safeMode
        val ctx = context?.applicationContext ?: appContextRef
        if (ctx != null) {
            appContextRef = ctx
            try {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_VOICE_ISOLATION_MODE, safeMode)
                    .apply()
            } catch (_: Throwable) {}
        }
        runOnMain {
            agoraEngine?.let { eng ->
                applyAggressiveVoiceIsolationParams(eng)
            }
            refreshMediaDuckState(ctx)
        }
    }

    fun isExternalHeadsetConnected(context: Context?): Boolean {
        val ctx = context?.applicationContext ?: appContextRef ?: return false
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                outputs.any { d ->
                    when (d.type) {
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> true
                        else -> {
                            // BLE headset (API 31+)
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                am.isWiredHeadsetOn || am.isBluetoothA2dpOn || am.isBluetoothScoOn
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshMediaDuckState(context: Context? = appContextRef) {
        val headset = isExternalHeadsetConnected(context)
        val micLive = isWatchPartyMode && isWatchPartyAudioOn.get() && !isStealthSession
        val mode = voiceIsolationModeState
        val targetFactor = when {
            !micLive -> 1.0f
            mode == VOICE_ISOLATION_OFF -> 1.0f
            headset -> 1.0f // Headphones eliminate speaker-to-mic acoustic leak naturally
            mode == VOICE_ISOLATION_STRICT_MUTE -> 0.0f // Complete silence from local speaker while talking
            else -> 0.16f // Smart Duck: quiet local speaker so mic only hears the user's voice
        }
        val prevHeadset = isHeadsetConnectedState
        val prevFactor = mediaDuckFactorState
        isHeadsetConnectedState = headset
        mediaDuckFactorState = targetFactor
        if (abs(prevFactor - targetFactor) > 0.005f || prevHeadset != headset) {
            Log.d(TAG, "[VOICE-ISOLATION] mode=$mode micLive=$micLive headset=$headset duckFactor=$targetFactor")
            runOnMain {
                mediaDuckListeners.forEach { cb ->
                    try { cb(targetFactor) } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun applyAggressiveVoiceIsolationParams(engine: RtcEngine) {
        val isolate = voiceIsolationModeState != VOICE_ISOLATION_OFF
        val effectiveAns = ansEnabled.get() || isolate
        val effectiveAec = aecEnabled.get() || isolate
        val effectiveAgc = agcEnabled.get() || isolate
        try {
            // Switch Watch-Party voice to Speech-Optimized Echo Cancellation scenario (no music bleed!)
            if (isolate) {
                engine.setAudioProfile(Constants.AUDIO_PROFILE_SPEECH_STANDARD)
                engine.setAudioScenario(Constants.AUDIO_SCENARIO_CHATROOM)
            } else if (isWatchPartyMode) {
                engine.setAudioProfile(Constants.AUDIO_PROFILE_MUSIC_STANDARD)
                engine.setAudioScenario(Constants.AUDIO_SCENARIO_GAME_STREAMING)
            } else {
                engine.setAudioProfile(Constants.AUDIO_PROFILE_SPEECH_STANDARD)
                engine.setAudioScenario(Constants.AUDIO_SCENARIO_CHATROOM)
            }
        } catch (_: Throwable) {}
        try {
            // Mode 1 = AINS_MODE_AGGRESSIVE (removes background video/TV/game noise from mic)
            engine.setAINSMode(effectiveAns, if (isolate) 1 else 0)
        } catch (_: Throwable) {}
        try {
            engine.setParameters("{\"che.audio.keep.audiosession\":true}")
            engine.setParameters("{\"che.audio.enable.aec\":$effectiveAec}")
            engine.setParameters("{\"che.audio.enable.ns\":$effectiveAns}")
            engine.setParameters("{\"che.audio.enable.agc\":$effectiveAgc}")
            if (isolate) {
                // Aggressive NLP + AI AEC to block loudspeaker video playback from leaking into peer's ears
                engine.setParameters("{\"che.audio.aec.nlp_aggressiveness\":3}")
                engine.setParameters("{\"che.audio.aiaec.working_mode\":1}")
                engine.setParameters("{\"che.audio.sf.enabled\":true}")
                engine.setParameters("{\"che.audio.aec.split_srate_for_48k\":16000}")
            }
        } catch (_: Throwable) {}
    }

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
    var zegoAuthModeState by mutableStateOf("token007")
        private set

    // 1-to-1 video views & bound caches
    @Volatile private var localVideoView: TextureView? = null
    @Volatile private var attachedLocalSurface: TextureView? = null
    @Volatile private var isPreviewActive: Boolean = false
    @Volatile private var remoteVideoView: TextureView? = null
    @Volatile private var attachedRemoteSurface: TextureView? = null
    @Volatile private var attachedRemoteUid: Int = 0
    @Volatile private var attachedRemoteStreamId: String? = null
    @Volatile private var activeRemoteUid: Int = 0
    @Volatile private var activeRemoteStreamId: String? = null
    @Volatile private var isRemoteVideoOn: Boolean = false
    @Volatile private var isCurrentCallVideoMode: Boolean = false

    // Agora UID <-> userAccount & Watch-Party multi-participant video views
    @Volatile private var watchPartyLocalView: TextureView? = null
    private val watchPartyRemoteViews = ConcurrentHashMap<String, TextureView>()
    private val watchPartyBoundViews = ConcurrentHashMap<Int, Int>() // remoteUid -> View identityHashCode
    private val remoteUidToUser = ConcurrentHashMap<Int, String>() // agoraUid -> rawKey(userId)
    private val remoteUserToUid = ConcurrentHashMap<String, Int>() // rawKey/alphaKey -> agoraUid
    private val remoteActiveUids = ConcurrentHashMap.newKeySet<Int>()
    private val remoteUserStreams = ConcurrentHashMap<String, String>() // normalized uid -> stream label
    private val remoteStreamToUser = ConcurrentHashMap<String, String>() // stream label -> normalized uid
    private val mutedRemoteUsers = ConcurrentHashMap.newKeySet<String>()
    private val remoteCameraOpenUids = ConcurrentHashMap<Int, Boolean>()
    private val remoteCameraOpenKeys = ConcurrentHashMap<String, Boolean>()
    private val remoteVideoReadyUids = ConcurrentHashMap<Int, Boolean>()
    private val remoteVideoReadyKeys = ConcurrentHashMap<String, Boolean>()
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

    private fun resolveConfigKeysSnapshot(context: Context): String {
        val appCtx = context.applicationContext ?: context
        val cachePrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val clientPrefs = appCtx.getSharedPreferences("ps1_cloudflare_prefs", Context.MODE_PRIVATE)
        val cachedAppId = clientPrefs.getString("agora_app_id", "").orEmpty().trim()
            .ifEmpty { cachePrefs.getString("app_id", "").orEmpty().trim() }
        val finalAppId = cachedAppId.ifEmpty { DEFAULT_AGORA_APP_ID }
        val cachedHasCert = clientPrefs.getBoolean("agora_has_certificate", serverHasCertificate)

        lastAppIdPrefix = finalAppId.take(10).ifEmpty { "EMPTY" }
        lastAppSignStatus = when {
            activeAgoraToken.isNotEmpty() -> "TOKEN_007"
            cachedHasCert || serverHasCertificate -> "CERT_READY"
            else -> "APP_ID_ONLY"
        }
        activeAgoraAuthMode = if (cachedHasCert || serverHasCertificate || activeAgoraToken.isNotEmpty()) "token007" else "appid_only"
        lastZegoConfigStatus = if (finalAppId.length == 32) "VALID" else "MISSING"
        return finalAppId
    }

    private fun syncDiagnosticStates(note: String? = null) {
        if (note != null) {
            lastDiagnosticNote = note
        }
        val snapshotNote = lastDiagnosticNote
        val snapshotAuthMode = activeAgoraAuthMode
        val snapshotStreams = remoteActiveUids.map { uid ->
            val u = remoteUidToUser[uid]
            if (!u.isNullOrBlank()) "$u(#$uid)" else "#$uid"
        }
        val streamsLabel = "${snapshotStreams.size} (${snapshotStreams.joinToString(", ").ifEmpty { "none" }})"
        runOnMain {
            engineCreatedState = agoraEngine != null && isInitialized.get()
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

    fun isRemoteStreamActive(): Boolean = activeRemoteStreamId != null || remoteActiveUids.isNotEmpty()

    fun isRemoteVideoEnabled(): Boolean = isRemoteVideoOn

    fun hasWatchPartyRemoteStream(userId: String): Boolean = findRemoteUidForUser(userId) != null

    fun isWatchPartyRemoteCameraOpen(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        if (remoteCameraOpenKeys[rawKey] == true || remoteCameraOpenKeys[alphaKey] == true) return true
        val uid = findRemoteUidForUser(userId) ?: return false
        return remoteCameraOpenUids[uid] == true || remoteVideoReadyUids[uid] == true
    }

    fun isWatchPartyVideoReady(userId: String): Boolean {
        if (userId.isBlank()) return false
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        if (remoteVideoReadyKeys[rawKey] == true || remoteVideoReadyKeys[alphaKey] == true) return true
        val uid = findRemoteUidForUser(userId) ?: return false
        return remoteVideoReadyUids[uid] == true
    }

    private fun normalizeKey(raw: String): String = raw.trim().lowercase()

    private fun normalizeAlphaKey(raw: String): String {
        val cleaned = raw.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_')
        return cleaned.ifEmpty { "u_${abs(raw.trim().hashCode().toLong())}" }
    }

    private fun sanitizeAgoraChannelName(roomId: String): String {
        val cleaned = roomId.trim().replace(Regex("[^a-zA-Z0-9 _!#\$%&()+\\-:;<=>.?@\\[\\]^{|}~]"), "_")
        return if (cleaned.isNotEmpty()) cleaned.take(64) else "room_default"
    }

    private fun sanitizeAgoraAccount(userId: String): String {
        val cleaned = userId.trim().replace(Regex("[^a-zA-Z0-9 _!#\$%&()+\\-:;<=>.?@\\[\\]^{|}~]"), "_").trim()
        return if (cleaned.isNotEmpty()) cleaned.take(255) else "u_${abs(userId.hashCode().toLong())}"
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
            return sanitizeAgoraAccount(trimmed)
        }
        val fromClient = CloudflareClient.getCurrentUserId(context).trim()
        if (fromClient.isNotEmpty() && !fromClient.equals("user_me", ignoreCase = true)) {
            return sanitizeAgoraAccount(fromClient)
        }
        val fallbackName = CloudflareClient.getCurrentUsername(context).trim().ifEmpty { "guest_user" }
        return sanitizeAgoraAccount(fallbackName)
    }

    private fun findRemoteUidForUser(userId: String): Int? {
        if (userId.isBlank()) return null
        val rawKey = normalizeKey(userId)
        val alphaKey = normalizeAlphaKey(userId)
        remoteUserToUid[rawKey]?.let { return it }
        remoteUserToUid[alphaKey]?.let { return it }
        val fallbackKey = remoteUidToUser.entries.firstOrNull { (_, mappedUser) ->
            mappedUser == rawKey ||
                mappedUser == alphaKey ||
                normalizeAlphaKey(mappedUser) == alphaKey
        }?.key
        return fallbackKey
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
            Log.w(TAG, "[AGORA-DIAG] pushTelemetry skipped: roomId='$rId' userId='$uId'")
            syncDiagnosticStates("telemetry_skipped: roomId='$rId' userId='$uId'")
            return
        }

        val streamsDesc = if (remoteActiveUids.isEmpty()) {
            "NO_STREAMS"
        } else {
            remoteActiveUids.joinToString(",") { uid ->
                val userLabel = remoteUidToUser[uid] ?: "uid_$uid"
                val key = uid.toString()
                val res = remoteVideoResolutions[key] ?: if (remoteVideoReadyUids[uid] == true) "VIDEO_OK" else "AUDIO_OR_PENDING"
                "$userLabel->#$uid($res)"
            }
        }
        val engineFlag = agoraEngine != null && isInitialized.get()
        val pubSummary = "State=$lastPublishStateText | engine=$engineFlag | agoraApp=$lastAppIdPrefix | auth=$lastAppSignStatus | stream=${pendingPublishStreamId ?: "none"} | pub=${isPublishing.get()} | micMuted=${isMicMuted.get()} | camOn=${isCameraOn.get()} | err=$lastPublishErrorCode | note=${lastDiagnosticNote.take(80)}"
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

        val cleanRoomId = sanitizeAgoraChannelName(roomId)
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

        val engineFlag = agoraEngine != null && isInitialized.get()
        val streamsDesc = if (remoteActiveUids.isEmpty()) {
            "NO_STREAMS"
        } else {
            remoteActiveUids.joinToString(",") { uid -> "${remoteUidToUser[uid] ?: "uid_$uid"}->#$uid" }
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
            publishStatus = "$eventTag | state=$lastPublishStateText | engine=$engineFlag | agoraApp=$lastAppIdPrefix | auth=$lastAppSignStatus | stream=${pendingPublishStreamId ?: "pending"} | micMuted=${isMicMuted.get()} | camOn=${isCameraOn.get()}",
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

    private fun applyNaturalCameraFraming(engine: RtcEngine) {
        try {
            val cfg = VideoEncoderConfiguration(
                VideoEncoderConfiguration.VideoDimensions(480, 640),
                VideoEncoderConfiguration.FRAME_RATE.FRAME_RATE_FPS_24,
                VideoEncoderConfiguration.STANDARD_BITRATE,
                VideoEncoderConfiguration.ORIENTATION_MODE.ORIENTATION_MODE_FIXED_PORTRAIT
            )
            engine.setVideoEncoderConfiguration(cfg)
        } catch (e: Throwable) {
            Log.w(TAG, "[AGORA-CAM] setVideoEncoderConfiguration warning: ${e.message}")
        }
        try {
            engine.setCameraZoomFactor(1.0f)
        } catch (_: Throwable) {}
    }

    private fun applyCameraDirection(engine: RtcEngine, front: Boolean, forceSwitchIfActive: Boolean = false) {
        try {
            val dir = if (front) {
                CameraCapturerConfiguration.CAMERA_DIRECTION.CAMERA_FRONT
            } else {
                CameraCapturerConfiguration.CAMERA_DIRECTION.CAMERA_REAR
            }
            engine.setCameraCapturerConfiguration(CameraCapturerConfiguration(dir))
            if (forceSwitchIfActive && appliedCameraFront != front && (isPreviewActive || isCameraOn.get() || isWatchPartyCameraOn.get())) {
                engine.switchCamera()
            }
            appliedCameraFront = front
            applyNaturalCameraFraming(engine)
        } catch (e: Throwable) {
            Log.w(TAG, "[AGORA-CAM] applyCameraDirection warning: ${e.message}")
        }
    }

    @Volatile private var appliedWatchPartyAudioConfig: Boolean? = null

    private fun applyVoiceAudioSettings(engine: RtcEngine, speaker: Boolean) {
        val watchPartyNow = isWatchPartyMode
        val needsProfileUpdate = appliedWatchPartyAudioConfig != watchPartyNow
        if (needsProfileUpdate) {
            appliedWatchPartyAudioConfig = watchPartyNow
            try {
                engine.enableAudio()
            } catch (_: Throwable) {}
            try {
                applyAggressiveVoiceIsolationParams(engine)
            } catch (_: Throwable) {}
        }
        try {
            engine.setDefaultAudioRoutetoSpeakerphone(speaker)
            engine.setEnableSpeakerphone(speaker)
        } catch (_: Throwable) {}
        try {
            engine.adjustRecordingSignalVolume(100)
            engine.adjustPlaybackSignalVolume(100)
            engine.muteAllRemoteAudioStreams(false)
            engine.muteAllRemoteVideoStreams(false)
        } catch (_: Throwable) {}
    }

    private fun ensureCustomVideoAudioTrackCreated(engine: RtcEngine): Int {
        if (customVideoAudioTrackId >= 0) return customVideoAudioTrackId
        return try {
            val cfg = AudioTrackConfig().apply {
                enableLocalPlayback = false
            }
            val tid = engine.createCustomAudioTrack(Constants.AudioTrackType.AUDIO_TRACK_MIXABLE, cfg)
            if (tid >= 0) {
                customVideoAudioTrackId = tid
                Log.d(TAG, "[AGORA-CUSTOM-AUDIO] Created custom video audio track id=$tid")
            } else {
                Log.w(TAG, "[AGORA-CUSTOM-AUDIO] createCustomAudioTrack returned error code=$tid")
            }
            tid
        } catch (e: Throwable) {
            Log.w(TAG, "[AGORA-CUSTOM-AUDIO] createCustomAudioTrack failed: ${e.message}")
            -1
        }
    }

    private fun destroyCustomVideoAudioTrack(engine: RtcEngine? = agoraEngine) {
        val tid = customVideoAudioTrackId
        customVideoAudioTrackId = -1
        isVideoAudioBroadcastEnabled.set(false)
        if (tid >= 0 && engine != null) {
            try {
                engine.destroyCustomAudioTrack(tid)
                Log.d(TAG, "[AGORA-CUSTOM-AUDIO] Destroyed custom video audio track id=$tid")
            } catch (_: Throwable) {}
        }
    }

    /**
     * Enable or disable broadcasting the Watch-Party ExoPlayer PCM video audio into Agora channel.
     */
    fun setWatchPartyVideoAudioBroadcast(enabled: Boolean) {
        isVideoAudioBroadcastEnabled.set(enabled)
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                if (isWatchPartyMode && !isStealthSession) {
                    if (enabled) {
                        ensureCustomVideoAudioTrackCreated(engine)
                    }
                    syncWatchPartyPublishingOnMain(engine)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-CUSTOM-AUDIO] setWatchPartyVideoAudioBroadcast error: ${e.message}")
            }
        }
    }

    /**
     * Push decoded 16-bit PCM audio frames (from ExoPlayer TeeAudioProcessor) into the Watch-Party Agora channel.
     */
    fun pushWatchPartyVideoAudioFrame(pcmData: ByteArray, sampleRate: Int, channels: Int) {
        if (!isWatchPartyMode || isStealthSession || !isVideoAudioBroadcastEnabled.get()) return
        if (roomLoginState != RoomLoginState.LOGGED_IN || pcmData.isEmpty()) return
        val engine = agoraEngine ?: return
        val tid = customVideoAudioTrackId
        if (tid < 0) return
        val safeRate = if (sampleRate in 8000..96000) sampleRate else 44100
        val safeChannels = channels.coerceIn(1, 2)
        lastCustomAudioSampleRate = safeRate
        lastCustomAudioChannels = safeChannels
        try {
            engine.pushExternalAudioFrame(
                pcmData,
                0L,
                safeRate,
                safeChannels,
                Constants.BytesPerSample.TWO_BYTES_PER_SAMPLE,
                tid
            )
        } catch (_: Throwable) {}
    }

    private fun buildChannelMediaOptions(
        isWatchParty: Boolean,
        stealth: Boolean,
        pubAudio: Boolean,
        pubVideo: Boolean
    ): ChannelMediaOptions {
        val wantCustomAudio = isWatchParty && !stealth && isVideoAudioBroadcastEnabled.get() && customVideoAudioTrackId >= 0
        val shouldBroadcast = !stealth && (!isWatchParty || pubAudio || pubVideo || wantCustomAudio)
        return ChannelMediaOptions().apply {
            channelProfile = if (isWatchParty) {
                Constants.CHANNEL_PROFILE_LIVE_BROADCASTING
            } else {
                Constants.CHANNEL_PROFILE_COMMUNICATION
            }
            clientRoleType = if (shouldBroadcast) {
                Constants.CLIENT_ROLE_BROADCASTER
            } else {
                Constants.CLIENT_ROLE_AUDIENCE
            }
            publishMicrophoneTrack = !stealth && pubAudio
            publishCameraTrack = !stealth && pubVideo
            publishCustomAudioTrack = wantCustomAudio
            if (wantCustomAudio) {
                publishCustomAudioTrackId = customVideoAudioTrackId
            }
            autoSubscribeAudio = true
            autoSubscribeVideo = true
            enableAudioRecordingOrPlayout = true
        }
    }

    private fun whenTextureReady(
        view: TextureView,
        tag: String,
        onReady: (TextureView) -> Unit
    ) {
        if (view.isAvailable && view.surfaceTexture != null) {
            onReady(view)
            return
        }
        Log.d(TAG, "[AGORA-VIDEO] Waiting for SurfaceTexture before binding ($tag)")
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (view.surfaceTextureListener === this) {
                    view.surfaceTextureListener = null
                }
                Log.d(TAG, "[AGORA-VIDEO] SurfaceTexture available ($tag ${width}x${height}) -> binding VideoCanvas")
                runOnMain { onReady(view) }
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
    }

    private fun bindLocalPreviewSafe(engine: RtcEngine, view: TextureView, isWatchParty: Boolean) {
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
                applyCameraDirection(engine, isFrontCamera.get(), forceSwitchIfActive = false)
                engine.enableVideo()
                engine.enableLocalVideo(true)
                engine.muteLocalVideoStream(false)
                engine.setupLocalVideo(
                    VideoCanvas(
                        readyView,
                        if (isWatchParty) VideoCanvas.RENDER_MODE_FIT else VideoCanvas.RENDER_MODE_HIDDEN,
                        0
                    )
                )
                engine.startPreview()
                applyNaturalCameraFraming(engine)
                attachedLocalSurface = readyView
                isPreviewActive = true
                Log.d(TAG, "[AGORA-PUBLISH] Local preview bound (watchParty=$isWatchParty, front=${isFrontCamera.get()})")
            } catch (e: Throwable) {
                Log.e(TAG, "[AGORA-ERROR] bindLocalPreviewSafe failed: ${e.message}", e)
            }
        }
    }

    private fun bindRemoteVideoForUid(
        engine: RtcEngine,
        uid: Int,
        mappedUserKey: String? = null,
        forceRebind: Boolean = false
    ) {
        if (uid == 0) return
        val userKey = mappedUserKey?.ifBlank { null } ?: remoteUidToUser[uid]
        val rawKey = userKey?.let { normalizeKey(it) }
        val alphaKey = userKey?.let { normalizeAlphaKey(it) }
        val isUserMuted = (rawKey != null && mutedRemoteUsers.contains(rawKey)) ||
            (alphaKey != null && mutedRemoteUsers.contains(alphaKey))

        try {
            engine.muteRemoteAudioStream(uid, isUserMuted)
            engine.adjustUserPlaybackSignalVolume(uid, if (isUserMuted) 0 else 100)
            engine.muteRemoteVideoStream(uid, false)

            val view = if (isWatchPartyMode) {
                (rawKey?.let { watchPartyRemoteViews[it] } ?: alphaKey?.let { watchPartyRemoteViews[it] })
            } else {
                remoteVideoView
            }

            if (view != null && (!view.isAvailable || view.surfaceTexture == null)) {
                whenTextureReady(view, "remote_${rawKey ?: uid}") { readyView ->
                    val currentTarget = if (isWatchPartyMode) {
                        (rawKey?.let { watchPartyRemoteViews[it] } ?: alphaKey?.let { watchPartyRemoteViews[it] })
                    } else {
                        remoteVideoView
                    }
                    if (currentTarget === readyView && remoteActiveUids.contains(uid)) {
                        bindRemoteVideoForUid(engine, uid, userKey, forceRebind = true)
                    }
                }
                return
            }

            if (view != null) {
                val viewHash = System.identityHashCode(view)
                val prevViewHash = watchPartyBoundViews[uid] ?: 0
                if (!forceRebind && prevViewHash == viewHash && (isWatchPartyMode || attachedRemoteSurface === view)) {
                    return
                }
                engine.setupRemoteVideo(
                    VideoCanvas(
                        view,
                        if (isWatchPartyMode) VideoCanvas.RENDER_MODE_FIT else VideoCanvas.RENDER_MODE_HIDDEN,
                        uid
                    )
                )
                watchPartyBoundViews[uid] = viewHash
                if (!isWatchPartyMode) {
                    attachedRemoteSurface = view
                    attachedRemoteUid = uid
                    attachedRemoteStreamId = uid.toString()
                }
                lastPlayStateText = "PLAYING_VIDEO"
                syncDiagnosticStates("Bound remote VideoCanvas uid=$uid user=${userKey ?: "unknown"}")
                Log.d(TAG, "[AGORA-PLAY] setupRemoteVideo uid=$uid view=$viewHash user=${userKey ?: "unknown"}")
            } else {
                watchPartyBoundViews.remove(uid)
                if (!isWatchPartyMode && attachedRemoteUid == uid) {
                    engine.setupRemoteVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, uid))
                    attachedRemoteSurface = null
                    attachedRemoteUid = 0
                }
                if (lastPlayStateText == "NO_PLAY") {
                    lastPlayStateText = "PLAYING_AUDIO"
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "[AGORA-ERROR] bindRemoteVideoForUid failed (uid=$uid): ${e.message}", e)
            lastPlayStateText = "PLAY_EXCEPTION"
            lastPlayErrorCode = -1
            syncDiagnosticStates("bindRemoteVideoForUid error (uid=$uid): ${e.message}")
        }
    }

    fun attachLocalVideoView(view: TextureView?) {
        localVideoView = view
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                if (view != null && isCameraOn.get() && hasCameraPermission(appContextRef)) {
                    bindLocalPreviewSafe(engine, view, isWatchParty = false)
                } else if (view == null && localVideoView == null) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0))
                    if (!isCameraOn.get() && !isWatchPartyCameraOn.get()) {
                        engine.stopPreview()
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] attachLocalVideoView warning: ${e.message}")
            }
        }
    }

    fun attachRemoteVideoView(view: TextureView?) {
        remoteVideoView = view
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                val targetUid = if (activeRemoteUid != 0) activeRemoteUid else remoteActiveUids.firstOrNull() ?: 0
                if (targetUid == 0) {
                    if (view == null && remoteVideoView == null) {
                        attachedRemoteSurface = null
                        attachedRemoteUid = 0
                        attachedRemoteStreamId = null
                    }
                    return@runOnMain
                }
                if (view != null) {
                    val sameSurface = attachedRemoteSurface === view &&
                        attachedRemoteUid == targetUid &&
                        view.isAvailable
                    if (sameSurface) return@runOnMain
                    bindRemoteVideoForUid(engine, targetUid, remoteUidToUser[targetUid], forceRebind = false)
                } else if (remoteVideoView == null) {
                    bindRemoteVideoForUid(engine, targetUid, remoteUidToUser[targetUid], forceRebind = false)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] attachRemoteVideoView warning: ${e.message}")
            }
        }
    }

    fun attachWatchPartyLocalView(view: TextureView?) {
        watchPartyLocalView = view
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                if (view != null && isWatchPartyCameraOn.get() && hasCameraPermission(appContextRef)) {
                    bindLocalPreviewSafe(engine, view, isWatchParty = true)
                } else if (view == null && watchPartyLocalView == null) {
                    attachedLocalSurface = null
                    isPreviewActive = false
                    engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0))
                    engine.stopPreview()
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] attachWatchPartyLocalView warning: ${e.message}")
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
                val engine = agoraEngine ?: return@runOnMain
                val remoteUid = findRemoteUidForUser(userId)
                if (remoteUid == null) {
                    if (view != null) {
                        Log.d(TAG, "[AGORA-PLAY] TextureView ready for $userId, awaiting Agora uid mapping")
                    }
                    return@runOnMain
                }
                if (view == null) {
                    if (watchPartyRemoteViews[rawKey] == null && watchPartyRemoteViews[alphaKey] == null) {
                        watchPartyBoundViews.remove(remoteUid)
                        engine.setupRemoteVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, remoteUid))
                    }
                    return@runOnMain
                }
                val viewHash = System.identityHashCode(view)
                if (watchPartyBoundViews[remoteUid] == viewHash && view.isAvailable) {
                    return@runOnMain
                }
                bindRemoteVideoForUid(engine, remoteUid, rawKey, forceRebind = true)
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] attachWatchPartyRemoteView warning ($userId): ${e.message}")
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
     * Initialize Agora RtcEngine and fetch live AppID + Token007 from Cloudflare Worker.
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

        val targetChannel = sanitizeAgoraChannelName(currentRoomId.ifEmpty { "lobby" })
        val targetAccount = sanitizeAgoraAccount(
            currentSafeUserId.trim()
                .ifEmpty { CloudflareClient.getCurrentUserId(appCtx).trim() }
                .ifEmpty { CloudflareClient.getCurrentUsername(appCtx).trim() }
                .ifEmpty { "guest_user" }
        )

        val canModifyEngine = loggedInRoomId.isEmpty() && !isPublishing.get() && remoteActiveUids.isEmpty()
        val needsModeRecreate = agoraEngine != null &&
            initializedForWatchParty != null &&
            initializedForWatchParty != forWatchParty &&
            canModifyEngine

        val tokenMatchesChannel = activeTokenChannelId == targetChannel &&
            activeTokenUserAccount == targetAccount &&
            activeAgoraToken.isNotEmpty() &&
            (System.currentTimeMillis() - lastConfigFetchMs < 20 * 60 * 1000L)

        if (!forceRecreate &&
            !needsModeRecreate &&
            isInitialized.get() &&
            agoraEngine != null &&
            activeEngineAppId.length == 32 &&
            (tokenMatchesChannel || !serverHasCertificate)
        ) {
            callback?.invoke(true)
            return
        }

        val shouldStartInit = synchronized(initLock) {
            if (callback != null) pendingInitCallbacks.add(callback)
            isInitializing.compareAndSet(false, true)
        }
        if (!shouldStartInit) return

        val fallbackAppId = resolveConfigKeysSnapshot(appCtx)
        val cachePrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        syncDiagnosticStates("initEngine fetching Agora config + Token007 (channel=$targetChannel)")

        rtcNetworkExecutor.execute {
            val liveAuth = CloudflareClient.fetchAgoraAuthSync(
                context = appCtx,
                channelId = if (currentRoomId.isNotBlank()) targetChannel else "",
                userId = targetAccount,
                forceFresh = true,
                timeoutMs = 3500L
            )
            if (liveAuth.fromServer) {
                lastConfigFetchMs = System.currentTimeMillis()
            }

            val finalAppId = liveAuth.appId.trim().ifEmpty { fallbackAppId }
            if (liveAuth.fromServer && finalAppId.length == 32) {
                cachePrefs.edit().putString("app_id", finalAppId).apply()
            }

            activeAgoraToken = liveAuth.token
            activeTokenChannelId = if (liveAuth.token.isNotEmpty() && currentRoomId.isNotBlank()) targetChannel else ""
            activeTokenUserAccount = if (liveAuth.token.isNotEmpty()) targetAccount else ""
            serverHasCertificate = liveAuth.hasCertificate
            activeAgoraAuthMode = if (liveAuth.hasCertificate || liveAuth.token.isNotEmpty()) "token007" else "appid_only"

            lastAppIdPrefix = finalAppId.take(10).ifEmpty { "EMPTY" }
            lastAppSignStatus = when {
                activeAgoraToken.isNotEmpty() -> "TOKEN_007"
                liveAuth.hasCertificate -> "CERT_NO_ROOM"
                else -> "APP_ID_ONLY"
            }
            lastZegoConfigStatus = if (finalAppId.length == 32) "VALID" else "MISSING"
            syncDiagnosticStates("Agora keys ready (appId=$lastAppIdPrefix auth=$lastAppSignStatus)")

            val performCreate = {
                try {
                    val credentialsMatch = agoraEngine != null &&
                        isInitialized.get() &&
                        activeEngineAppId == finalAppId &&
                        (initializedForWatchParty == null || initializedForWatchParty == forWatchParty)

                    if (!forceRecreate && credentialsMatch) {
                        syncDiagnosticStates("initEngine reused Agora engine (appId=$lastAppIdPrefix)")
                        dispatchInitCallbacks(true)
                    } else {
                        val app = (appCtx as? Application)
                            ?: (appCtx.applicationContext as? Application)
                            ?: (context as? Application)
                        if (app == null || finalAppId.length != 32) {
                            lastZegoConfigStatus = "MISSING"
                            lastLoginResultText = "INIT_FAILED"
                            lastLoginErrorCode = -1
                            Log.e(TAG, "[AGORA-ERROR] Agora init aborted: app=$app appId='$finalAppId'")
                            isInitialized.set(false)
                            syncDiagnosticStates("init aborted: invalid Agora AppID='$finalAppId'")
                            pushTelemetry(forceImmediate = true)
                            dispatchInitCallbacks(false)
                        } else {
                            val config = RtcEngineConfig().apply {
                                mContext = app
                                mAppId = finalAppId
                                mEventHandler = createAgoraEventHandler()
                                mChannelProfile = if (forWatchParty) {
                                    Constants.CHANNEL_PROFILE_LIVE_BROADCASTING
                                } else {
                                    Constants.CHANNEL_PROFILE_COMMUNICATION
                                }
                            }

                            val created = RtcEngine.create(config)
                            agoraEngine = created
                            initializedForWatchParty = forWatchParty
                            initializedForVideo = forVideoCall
                            if (created != null) {
                                activeEngineAppId = finalAppId
                                try {
                                    appliedWatchPartyAudioConfig = forWatchParty
                                    created.enableAudio()
                                    applyAggressiveVoiceIsolationParams(created)
                                    if (forVideoCall || forWatchParty) {
                                        applyNaturalCameraFraming(created)
                                    }
                                    if (forVideoCall) {
                                        created.enableVideo()
                                    }
                                    created.setDefaultAudioRoutetoSpeakerphone(forWatchParty || forVideoCall)
                                } catch (amErr: Throwable) {
                                    Log.w(TAG, "[AGORA-AUDIO] initial config warning: ${amErr.message}")
                                }
                                isInitialized.set(true)
                                syncDiagnosticStates("Agora engine created (appId=$lastAppIdPrefix auth=$lastAppSignStatus)")
                            } else {
                                activeEngineAppId = ""
                                isInitialized.set(false)
                                lastLoginResultText = "ENGINE_CREATE_NULL"
                                lastLoginErrorCode = -1
                                syncDiagnosticStates("RtcEngine.create returned null")
                                pushTelemetry(forceImmediate = true)
                            }
                            Log.d(
                                TAG,
                                "[AGORA-INIT] initialized=${isInitialized.get()} appId=$lastAppIdPrefix token=${activeAgoraToken.isNotEmpty()} watchParty=$forWatchParty"
                            )
                            dispatchInitCallbacks(isInitialized.get())
                        }
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] Failed to initialize Agora engine: ${e.message}", e)
                    isInitialized.set(false)
                    lastLoginResultText = "INIT_EXCEPTION"
                    lastLoginErrorCode = -1
                    syncDiagnosticStates("initEngine exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                    dispatchInitCallbacks(false)
                }
            }

            runOnMain {
                val credentialsDiffer = agoraEngine != null && activeEngineAppId != finalAppId
                val modeDiffers = agoraEngine != null &&
                    initializedForWatchParty != null &&
                    initializedForWatchParty != forWatchParty
                val mustRecreateNow = agoraEngine != null &&
                    (forceRecreate || credentialsDiffer || modeDiffers) &&
                    loggedInRoomId.isEmpty() &&
                    !isPublishing.get() &&
                    remoteActiveUids.isEmpty()

                if (mustRecreateNow) {
                    Log.d(TAG, "[AGORA-INIT] Recreating Agora engine (force=$forceRecreate credsDiff=$credentialsDiffer modeDiff=$modeDiffers)")
                    destroyCustomVideoAudioTrack(agoraEngine)
                    try {
                        RtcEngine.destroy()
                    } catch (_: Throwable) {}
                    agoraEngine = null
                    isInitialized.set(false)
                    activeEngineAppId = ""
                    initializedForWatchParty = null
                    appliedWatchPartyAudioConfig = null
                    watchPartyBoundViews.clear()
                    syncDiagnosticStates("Recreating Agora engine (appId=$lastAppIdPrefix)")
                    mainHandler.postDelayed({ performCreate() }, 250L)
                } else {
                    performCreate()
                }
            }
        }
    }

    private fun joinChannelWithFreshToken(
        engine: RtcEngine,
        cleanRoomId: String,
        cleanUserId: String,
        isWatchParty: Boolean,
        stealth: Boolean,
        pubAudio: Boolean,
        pubVideo: Boolean
    ) {
        val myToken = ++sessionTokenId
        val ctx = appContextRef

        val doJoin: (String) -> Unit = { resolvedToken ->
            runOnMain {
                if (myToken != sessionTokenId || currentRoomId != cleanRoomId) {
                    return@runOnMain
                }
                val eg = agoraEngine ?: return@runOnMain
                try {
                    // Re-evaluate live runtime permissions right before join so a prompt granted during token fetch works immediately!
                    val liveHasMic = hasRecordAudioPermission(appContextRef)
                    val liveHasCam = hasCameraPermission(appContextRef)
                    val effectivePubAudio = if (isWatchParty) {
                        !stealth && (isWatchPartyAudioOn.get() || pubAudio) && liveHasMic
                    } else {
                        !stealth && !isMicMuted.get() && (pendingMicUnmute || pubAudio) && liveHasMic
                    }
                    val effectivePubVideo = if (isWatchParty) {
                        !stealth && (isWatchPartyCameraOn.get() || pubVideo) && liveHasCam
                    } else {
                        !stealth && (isCameraOn.get() || pubVideo) && liveHasCam
                    }
                    if (!stealth && effectivePubAudio) {
                        eg.enableLocalAudio(true)
                        eg.muteLocalAudioStream(false)
                        isMicMuted.set(false)
                    }
                    if (isWatchParty && !stealth && isVideoAudioBroadcastEnabled.get()) {
                        ensureCustomVideoAudioTrackCreated(eg)
                    }
                    val options = buildChannelMediaOptions(
                        isWatchParty = isWatchParty,
                        stealth = stealth,
                        pubAudio = effectivePubAudio,
                        pubVideo = effectivePubVideo
                    )
                    val tokenParam: String? = resolvedToken.trim().ifEmpty { null }
                    val res = eg.joinChannelWithUserAccount(tokenParam, cleanRoomId, cleanUserId, options)
                    Log.d(TAG, "[AGORA-ROOM] joinChannelWithUserAccount(room=$cleanRoomId, account=$cleanUserId, hasToken=${tokenParam != null}, pubAudio=$effectivePubAudio, res=$res)")
                    if (res != 0) {
                        lastLoginResultText = "JOIN_CALL_ERR_$res"
                        lastLoginErrorCode = res
                        roomLoginState = RoomLoginState.IDLE
                        syncDiagnosticStates("joinChannelWithUserAccount returned $res")
                        pushTelemetry(forceImmediate = true)
                    } else {
                        syncDiagnosticStates("joinChannelWithUserAccount($cleanRoomId) called")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] joinChannelWithUserAccount threw: ${e.message}", e)
                    roomLoginState = RoomLoginState.IDLE
                    lastLoginResultText = "JOIN_EXCEPTION"
                    lastLoginErrorCode = -1
                    syncDiagnosticStates("joinChannel exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }

        val cachedMatch = activeTokenChannelId == cleanRoomId &&
            activeTokenUserAccount == cleanUserId &&
            activeAgoraToken.isNotEmpty()
        if (cachedMatch || ctx == null) {
            doJoin(if (cachedMatch) activeAgoraToken else "")
            return
        }

        rtcNetworkExecutor.execute {
            val auth = CloudflareClient.fetchAgoraAuthSync(
                context = ctx,
                channelId = cleanRoomId,
                userId = cleanUserId,
                forceFresh = true,
                timeoutMs = 3500L
            )
            if (auth.token.isNotEmpty()) {
                activeAgoraToken = auth.token
                activeTokenChannelId = cleanRoomId
                activeTokenUserAccount = cleanUserId
                lastConfigFetchMs = System.currentTimeMillis()
                lastAppSignStatus = "TOKEN_007"
            }
            serverHasCertificate = auth.hasCertificate
            doJoin(auth.token)
        }
    }

    private fun handleRemoteVideoStateChange(uid: Int, active: Boolean, ready: Boolean) {
        val mappedUser = remoteUidToUser[uid]
        if (uid == 0) return
        remoteCameraOpenUids[uid] = active
        if (ready) {
            remoteVideoReadyUids[uid] = true
        } else if (!active) {
            remoteVideoReadyUids[uid] = false
            remoteVideoResolutions.remove(uid.toString())
            if (remoteVideoResolutions.isEmpty()) lastVideoResolutionText = "0x0"
        }

        if (!isWatchPartyMode) {
            isRemoteVideoOn = active
            isRemoteVideoEnabledState = active
            try { onRemoteVideoEnabledChanged?.invoke(active) } catch (_: Throwable) {}
            if (active) {
                agoraEngine?.let { eg ->
                    bindRemoteVideoForUid(eg, uid, mappedUser, forceRebind = true)
                }
            }
        } else if (!mappedUser.isNullOrBlank()) {
            val alphaUid = normalizeAlphaKey(mappedUser)
            remoteCameraOpenKeys[mappedUser] = active
            remoteCameraOpenKeys[alphaUid] = active
            if (ready) {
                remoteVideoReadyKeys[mappedUser] = true
                remoteVideoReadyKeys[alphaUid] = true
            } else if (!active) {
                remoteVideoReadyKeys[mappedUser] = false
                remoteVideoReadyKeys[alphaUid] = false
            }
            if (active) {
                agoraEngine?.let { eg ->
                    bindRemoteVideoForUid(eg, uid, mappedUser, forceRebind = true)
                }
            }
            bumpWatchPartyRevision()
            try { onRemoteCameraStreamChanged?.invoke(mappedUser, active) } catch (_: Throwable) {}
        } else {
            // Mapped account hasn't arrived yet; still bind 1-to-1 / check UserInfo
            if (active) {
                agoraEngine?.let { eg ->
                    val info = UserInfo()
                    if (eg.getUserInfoByUid(uid, info) == 0 && !info.userAccount.isNullOrBlank()) {
                        registerRemoteUidAccount(uid, info.userAccount)
                    }
                    bindRemoteVideoForUid(eg, uid, remoteUidToUser[uid], forceRebind = true)
                }
            }
            bumpWatchPartyRevision()
        }
    }

    private fun registerRemoteUidAccount(uid: Int, rawAccount: String) {
        val cleanAcc = rawAccount.trim()
        if (uid == 0 || cleanAcc.isEmpty() || cleanAcc == currentSafeUserId) return
        val rawKey = normalizeKey(cleanAcc)
        val alphaKey = normalizeAlphaKey(cleanAcc)
        remoteUidToUser[uid] = rawKey
        remoteUserToUid[rawKey] = uid
        if (alphaKey != rawKey) {
            remoteUserToUid[alphaKey] = uid
        }
        val streamLabel = "agora_${uid}_${alphaKey}"
        remoteUserStreams[rawKey] = streamLabel
        remoteUserStreams[alphaKey] = streamLabel
        remoteStreamToUser[streamLabel] = rawKey

        agoraEngine?.let { eg ->
            val isUserMuted = mutedRemoteUsers.contains(rawKey) || mutedRemoteUsers.contains(alphaKey)
            try {
                eg.muteRemoteAudioStream(uid, isUserMuted)
                eg.adjustUserPlaybackSignalVolume(uid, if (isUserMuted) 0 else 100)
            } catch (_: Throwable) {}
            if (remoteCameraOpenUids[uid] == true) {
                remoteCameraOpenKeys[rawKey] = true
                remoteCameraOpenKeys[alphaKey] = true
            }
            if (remoteVideoReadyUids[uid] == true) {
                remoteVideoReadyKeys[rawKey] = true
                remoteVideoReadyKeys[alphaKey] = true
            }
            bindRemoteVideoForUid(eg, uid, rawKey, forceRebind = true)
        }
        if (isWatchPartyMode) {
            bumpWatchPartyRevision()
        }
    }

    private fun createAgoraEventHandler(): IRtcEngineEventHandler {
        return object : IRtcEngineEventHandler() {
            override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
                Log.d(TAG, "[AGORA-ROOM] onJoinChannelSuccess: channel=$channel uid=$uid elapsed=$elapsed")
                runOnMain {
                    try {
                        val joinedRoom = (channel ?: currentRoomId).trim()
                        if (currentRoomId.isEmpty() || joinedRoom != currentRoomId) {
                            Log.w(TAG, "[AGORA-ROOM] Ignoring stale join callback ($joinedRoom != $currentRoomId)")
                            return@runOnMain
                        }
                        loggedInRoomId = joinedRoom
                        activeLoginTargetRoomId = joinedRoom
                        roomLoginState = RoomLoginState.LOGGED_IN
                        loginRetryCount = 0
                        lastLoginResultText = "JOINED"
                        lastLoginErrorCode = 0
                        syncDiagnosticStates("Joined Agora channel=$joinedRoom uid=$uid")

                        val engine = agoraEngine
                        if (engine != null) {
                            val speakerRoute = if (isWatchPartyMode) true else isSpeakerOn.get()
                            isSpeakerOn.set(speakerRoute)
                            applyVoiceAudioSettings(engine, speakerRoute)

                            if (isWatchPartyMode) {
                                syncWatchPartyPublishingOnMain(engine)
                            } else {
                                val hasAudio = hasRecordAudioPermission(appContextRef)
                                val hasCam = hasCameraPermission(appContextRef)
                                val canPublishCam = isCameraOn.get() && hasCam
                                val shouldMuteMic = !hasAudio || !pendingMicUnmute || isMicMuted.get()
                                isMicMuted.set(shouldMuteMic)
                                try {
                                    engine.enableLocalAudio(hasAudio && !shouldMuteMic)
                                    engine.muteLocalAudioStream(shouldMuteMic)
                                    if (canPublishCam) {
                                        applyCameraDirection(engine, isFrontCamera.get(), forceSwitchIfActive = false)
                                        engine.enableVideo()
                                        engine.enableLocalVideo(true)
                                        engine.muteLocalVideoStream(false)
                                        localVideoView?.let { tv -> bindLocalPreviewSafe(engine, tv, isWatchParty = false) }
                                    } else {
                                        engine.enableLocalVideo(false)
                                        engine.muteLocalVideoStream(true)
                                        isPreviewActive = false
                                    }
                                    val opts = buildChannelMediaOptions(
                                        isWatchParty = false,
                                        stealth = false,
                                        pubAudio = hasAudio && !shouldMuteMic,
                                        pubVideo = canPublishCam
                                    )
                                    engine.updateChannelMediaOptions(opts)
                                    isPublishing.set((hasAudio && !shouldMuteMic) || canPublishCam)
                                    lastPublishStateText = if (isPublishing.get()) "PUBLISHING" else "MUTED_STANDBY"
                                    lastPublishErrorCode = 0
                                } catch (pe: Throwable) {
                                    Log.e(TAG, "[AGORA-ERROR] Post-join 1-to-1 setup error: ${pe.message}", pe)
                                }
                            }

                            remoteActiveUids.forEach { rUid ->
                                bindRemoteVideoForUid(engine, rUid, remoteUidToUser[rUid], forceRebind = true)
                            }
                        }
                        pushTelemetry(forceImmediate = true)
                        onCallConnected?.invoke()
                    } catch (e: Throwable) {
                        Log.e(TAG, "[AGORA-ERROR] onJoinChannelSuccess exception: ${e.message}", e)
                    }
                }
            }

            override fun onRejoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
                onJoinChannelSuccess(channel, uid, elapsed)
            }

            override fun onLocalUserRegistered(uid: Int, userAccount: String?) {
                Log.d(TAG, "[AGORA-ROOM] onLocalUserRegistered: uid=$uid account=$userAccount")
            }

            override fun onUserInfoUpdated(uid: Int, userInfo: UserInfo?) {
                val acc = userInfo?.userAccount?.trim().orEmpty()
                if (uid == 0 || acc.isEmpty()) return
                Log.d(TAG, "[AGORA-PLAY] onUserInfoUpdated: uid=$uid account=$acc")
                runOnMain {
                    try {
                        registerRemoteUidAccount(uid, acc)
                    } catch (_: Throwable) {}
                }
            }

            override fun onUserJoined(uid: Int, elapsed: Int) {
                Log.d(TAG, "[AGORA-PLAY] onUserJoined: uid=$uid elapsed=$elapsed")
                runOnMain {
                    try {
                        remoteActiveUids.add(uid)
                        activeRemoteUid = uid
                        activeRemoteStreamId = uid.toString()
                        lastPlayStateText = if (lastPlayStateText == "PLAYING_VIDEO") "PLAYING_VIDEO" else "PLAYING_AUDIO"
                        lastPlayErrorCode = 0

                        val engine = agoraEngine
                        if (engine != null) {
                            val info = UserInfo()
                            val res = try { engine.getUserInfoByUid(uid, info) } catch (_: Throwable) { -1 }
                            if (res == 0 && !info.userAccount.isNullOrBlank()) {
                                registerRemoteUidAccount(uid, info.userAccount)
                            } else {
                                bindRemoteVideoForUid(engine, uid, null, forceRebind = true)
                            }
                        }

                        if (!isWatchPartyMode && isCurrentCallVideoMode) {
                            isRemoteVideoOn = true
                            isRemoteVideoEnabledState = true
                            try { onRemoteVideoEnabledChanged?.invoke(true) } catch (_: Throwable) {}
                        }
                        if (isWatchPartyMode) {
                            bumpWatchPartyRevision()
                        }
                        val label = remoteUidToUser[uid] ?: uid.toString()
                        pushTelemetry(forceImmediate = true)
                        try { onRemoteStreamActiveChanged?.invoke(true) } catch (_: Throwable) {}
                        try { onRemoteUserJoined?.invoke(label) } catch (_: Throwable) {}
                    } catch (e: Throwable) {
                        Log.e(TAG, "[AGORA-ERROR] onUserJoined exception: ${e.message}", e)
                    }
                }
            }

            override fun onUserOffline(uid: Int, reason: Int) {
                Log.d(TAG, "[AGORA-PLAY] onUserOffline: uid=$uid reason=$reason")
                runOnMain {
                    try {
                        remoteActiveUids.remove(uid)
                        watchPartyBoundViews.remove(uid)
                        remoteCameraOpenUids.remove(uid)
                        remoteVideoReadyUids.remove(uid)
                        remoteVideoResolutions.remove(uid.toString())
                        if (remoteVideoResolutions.isEmpty()) lastVideoResolutionText = "0x0"

                        val mappedUser = remoteUidToUser.remove(uid)
                        if (!mappedUser.isNullOrBlank()) {
                            val rawKey = normalizeKey(mappedUser)
                            val alphaKey = normalizeAlphaKey(mappedUser)
                            remoteUserToUid.remove(rawKey)
                            remoteUserToUid.remove(alphaKey)
                            remoteCameraOpenKeys.remove(rawKey)
                            remoteCameraOpenKeys.remove(alphaKey)
                            remoteVideoReadyKeys.remove(rawKey)
                            remoteVideoReadyKeys.remove(alphaKey)
                            val removedStream = remoteUserStreams.remove(rawKey) ?: remoteUserStreams.remove(alphaKey)
                            if (removedStream != null) remoteStreamToUser.remove(removedStream)
                            try { onRemoteCameraStreamChanged?.invoke(rawKey, false) } catch (_: Throwable) {}
                        }

                        if (attachedRemoteUid == uid) {
                            attachedRemoteUid = 0
                            attachedRemoteSurface = null
                            attachedRemoteStreamId = null
                        }
                        if (activeRemoteUid == uid) {
                            activeRemoteUid = remoteActiveUids.firstOrNull() ?: 0
                            activeRemoteStreamId = if (activeRemoteUid != 0) activeRemoteUid.toString() else null
                        }
                        if (remoteActiveUids.isEmpty()) {
                            lastPlayStateText = "NO_PLAY"
                            isRemoteVideoOn = false
                            isRemoteVideoEnabledState = false
                            try { onRemoteVideoEnabledChanged?.invoke(false) } catch (_: Throwable) {}
                        }
                        try { agoraEngine?.setupRemoteVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, uid)) } catch (_: Throwable) {}
                        if (isWatchPartyMode) {
                            bumpWatchPartyRevision()
                        }
                        pushTelemetry(forceImmediate = true)
                        try { onRemoteStreamActiveChanged?.invoke(remoteActiveUids.isNotEmpty()) } catch (_: Throwable) {}
                        try { onRemoteUserLeft?.invoke(mappedUser ?: uid.toString()) } catch (_: Throwable) {}
                    } catch (e: Throwable) {
                        Log.e(TAG, "[AGORA-ERROR] onUserOffline exception: ${e.message}", e)
                    }
                }
            }

            override fun onRemoteVideoStateChanged(uid: Int, state: Int, reason: Int, elapsed: Int) {
                val active = state == Constants.REMOTE_VIDEO_STATE_STARTING || state == Constants.REMOTE_VIDEO_STATE_DECODING
                val ready = state == Constants.REMOTE_VIDEO_STATE_DECODING
                Log.d(TAG, "[AGORA-PLAY] onRemoteVideoStateChanged: uid=$uid state=$state reason=$reason")
                runOnMain {
                    try {
                        handleRemoteVideoStateChange(uid, active = active, ready = ready)
                        pushTelemetry(forceImmediate = true)
                    } catch (_: Throwable) {}
                }
            }

            override fun onUserEnableVideo(uid: Int, enabled: Boolean) {
                runOnMain {
                    try {
                        handleRemoteVideoStateChange(uid, active = enabled, ready = remoteVideoReadyUids[uid] == true)
                    } catch (_: Throwable) {}
                }
            }

            override fun onUserEnableLocalVideo(uid: Int, enabled: Boolean) {
                runOnMain {
                    try {
                        handleRemoteVideoStateChange(uid, active = enabled, ready = remoteVideoReadyUids[uid] == true)
                    } catch (_: Throwable) {}
                }
            }

            override fun onVideoSizeChanged(
                sourceType: Constants.VideoSourceType?,
                uid: Int,
                width: Int,
                height: Int,
                rotation: Int
            ) {
                if (uid == 0 || width <= 0 || height <= 0) return
                val resText = "${width}x${height}"
                Log.d(TAG, "[AGORA-PLAY] onVideoSizeChanged: uid=$uid $resText")
                runOnMain {
                    try {
                        remoteVideoResolutions[uid.toString()] = resText
                        lastVideoResolutionText = resText
                        handleRemoteVideoStateChange(uid, active = true, ready = true)
                        pushTelemetry(forceImmediate = true)
                    } catch (_: Throwable) {}
                }
            }

            override fun onRemoteAudioStateChanged(uid: Int, state: Int, reason: Int, elapsed: Int) {
                if (uid == 0) return
                if (state == Constants.REMOTE_AUDIO_STATE_STARTING || state == Constants.REMOTE_AUDIO_STATE_DECODING) {
                    runOnMain {
                        remoteActiveUids.add(uid)
                        if (lastPlayStateText == "NO_PLAY") lastPlayStateText = "PLAYING_AUDIO"
                    }
                }
            }

            override fun onTokenPrivilegeWillExpire(token: String?) {
                val rId = currentRoomId.trim()
                val uId = currentSafeUserId.trim()
                val ctx = appContextRef ?: return
                if (rId.isEmpty() || uId.isEmpty()) return
                rtcNetworkExecutor.execute {
                    val auth = CloudflareClient.fetchAgoraAuthSync(ctx, rId, uId, forceFresh = true, timeoutMs = 3500L)
                    if (auth.token.isNotEmpty()) {
                        activeAgoraToken = auth.token
                        activeTokenChannelId = rId
                        activeTokenUserAccount = uId
                        runOnMain {
                            try { agoraEngine?.renewToken(auth.token) } catch (_: Throwable) {}
                        }
                    }
                }
            }

            override fun onRequestToken() {
                onTokenPrivilegeWillExpire(null)
            }

            override fun onError(err: Int) {
                Log.e(TAG, "[AGORA-ERROR] onError code=$err room=$currentRoomId")
                runOnMain {
                    try {
                        lastLoginErrorCode = err
                        lastLoginResultText = "AGORA_ERR_$err"
                        roomLoginState = RoomLoginState.IDLE
                        syncDiagnosticStates(
                            when (err) {
                                109, 110 -> "فشل مصادقة Agora ($err): التوكن مفقود/غير صالح — تأكد من حفظ App Certificate في إعدادات البث"
                                101 -> "خطأ Agora (101): App ID غير صالح"
                                else -> "خطأ Agora رقم $err"
                            }
                        )
                        pushTelemetry(forceImmediate = true)

                        val ctx = appContextRef
                        if ((err == 109 || err == 110 || err == 17) && loginRetryCount < 2 && ctx != null && currentRoomId.isNotEmpty() && currentSafeUserId.isNotEmpty()) {
                            loginRetryCount++
                            val rId = currentRoomId
                            val uId = currentSafeUserId
                            val wp = isWatchPartyMode
                            val st = isStealthSession
                            val pubA = if (wp) isWatchPartyAudioOn.get() && hasRecordAudioPermission(ctx) else (!isMicMuted.get() && hasRecordAudioPermission(ctx))
                            val pubV = if (wp) isWatchPartyCameraOn.get() && hasCameraPermission(ctx) else (isCameraOn.get() && hasCameraPermission(ctx))
                            rtcNetworkExecutor.execute {
                                activeAgoraToken = ""
                                val auth = CloudflareClient.fetchAgoraAuthSync(ctx, rId, uId, forceFresh = true, timeoutMs = 3500L)
                                if (auth.token.isNotEmpty()) {
                                    activeAgoraToken = auth.token
                                    activeTokenChannelId = rId
                                    activeTokenUserAccount = uId
                                    runOnMain {
                                        val eg = agoraEngine ?: return@runOnMain
                                        if (currentRoomId == rId) {
                                            isIntentionalLogout = true
                                            pendingIntentionalLeaveChannels.add(rId)
                                            try { eg.leaveChannel() } catch (_: Throwable) {}
                                            roomLoginState = RoomLoginState.LOGGING_IN
                                            joinChannelWithFreshToken(eg, rId, uId, wp, st, pubA, pubV)
                                        }
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {}
                }
            }

            override fun onConnectionStateChanged(state: Int, reason: Int) {
                Log.d(TAG, "[AGORA-CONN] onConnectionStateChanged state=$state reason=$reason")
                if (state == Constants.CONNECTION_STATE_FAILED) {
                    runOnMain {
                        if (reason == Constants.CONNECTION_CHANGED_INVALID_TOKEN || reason == Constants.CONNECTION_CHANGED_TOKEN_EXPIRED) {
                            onError(if (reason == Constants.CONNECTION_CHANGED_TOKEN_EXPIRED) 109 else 110)
                        } else if (reason == Constants.CONNECTION_CHANGED_INVALID_APP_ID) {
                            onError(101)
                        }
                    }
                }
            }

            override fun onAudioRouteChanged(routing: Int) {
                Log.d(TAG, "[AGORA-ROUTE] onAudioRouteChanged routing=$routing")
                runOnMain { refreshMediaDuckState(appContextRef) }
            }

            override fun onLeaveChannel(stats: RtcStats?) {
                runOnMain {
                    val wasIntentional = isIntentionalLogout
                    isIntentionalLogout = false
                    val hadPendingIntentional = pendingIntentionalLeaveChannels.isNotEmpty()
                    if (hadPendingIntentional) {
                        pendingIntentionalLeaveChannels.clear()
                    }
                    // If we are currently in LOGGING_IN for a new room after leaving an old room,
                    // ignore the delayed onLeaveChannel from the previous room so we don't break the new join!
                    if ((wasIntentional || hadPendingIntentional) && roomLoginState == RoomLoginState.LOGGING_IN && currentRoomId.isNotEmpty()) {
                        Log.d(TAG, "[AGORA-ROOM] Ignoring delayed intentional onLeaveChannel while joining $currentRoomId")
                        return@runOnMain
                    }
                    loggedInRoomId = ""
                    roomLoginState = RoomLoginState.IDLE
                    isPublishing.set(false)
                    if (!wasIntentional && !hadPendingIntentional && !isWatchPartyMode && currentRoomId.isNotEmpty()) {
                        onCallDisconnected?.invoke("تم إنهاء جلسة Agora")
                    }
                }
            }
        }
    }

    private fun switchOutOfCurrentRoomIfNeeded(engine: RtcEngine, targetRoomId: String) {
        val roomToLeave = loggedInRoomId.ifEmpty { activeLoginTargetRoomId }
        if (roomToLeave.isNotEmpty() && roomToLeave != targetRoomId) {
            isIntentionalLogout = true
            pendingIntentionalLeaveChannels.add(roomToLeave)
            destroyCustomVideoAudioTrack(engine)
            try {
                engine.stopPreview()
                engine.enableLocalVideo(false)
                engine.muteLocalVideoStream(true)
                engine.enableLocalAudio(false)
                engine.muteLocalAudioStream(true)
                engine.leaveChannel()
            } catch (_: Throwable) {}
            remoteActiveUids.clear()
            remoteUidToUser.clear()
            remoteUserToUid.clear()
            remoteUserStreams.clear()
            remoteStreamToUser.clear()
            watchPartyBoundViews.clear()
            remoteCameraOpenUids.clear()
            remoteCameraOpenKeys.clear()
            remoteVideoReadyUids.clear()
            remoteVideoReadyKeys.clear()
            remoteVideoResolutions.clear()
            activeRemoteUid = 0
            activeRemoteStreamId = null
            loggedInRoomId = ""
            activeLoginTargetRoomId = ""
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

    private fun syncWatchPartyPublishingOnMain(engine: RtcEngine) {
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
            syncDiagnosticStates("Publish waiting for JOINED (state=$roomLoginState loggedIn='$loggedInRoomId')")
            pushTelemetry(forceImmediate = true)
            return
        }

        val hasAudioPerm = hasRecordAudioPermission(appContextRef)
        val hasCamPerm = hasCameraPermission(appContextRef)
        val wantAudio = isWatchPartyAudioOn.get() && hasAudioPerm
        val wantCam = isWatchPartyCameraOn.get() && hasCamPerm
        val wantCustomAudio = isVideoAudioBroadcastEnabled.get()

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

            if (wantAudio) {
                engine.enableLocalAudio(true)
                engine.muteLocalAudioStream(false)
                engine.adjustRecordingSignalVolume(100)
                isMicMuted.set(false)
            } else {
                engine.muteLocalAudioStream(true)
                engine.enableLocalAudio(false)
                isMicMuted.set(true)
            }

            if (wantCam) {
                applyCameraDirection(engine, isFrontCamera.get(), forceSwitchIfActive = false)
                engine.enableVideo()
                engine.enableLocalVideo(true)
                engine.muteLocalVideoStream(false)
                isCameraOn.set(true)
                watchPartyLocalView?.let { tv ->
                    bindLocalPreviewSafe(engine, tv, isWatchParty = true)
                }
            } else {
                engine.stopPreview()
                engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0))
                attachedLocalSurface = null
                isPreviewActive = false
                engine.enableLocalVideo(false)
                engine.muteLocalVideoStream(true)
                isCameraOn.set(false)
            }

            if (wantCustomAudio) {
                ensureCustomVideoAudioTrackCreated(engine)
            }

            val options = buildChannelMediaOptions(
                isWatchParty = true,
                stealth = false,
                pubAudio = wantAudio,
                pubVideo = wantCam
            )
            engine.updateChannelMediaOptions(options)

            if (wantAudio || wantCam || wantCustomAudio) {
                isPublishing.set(true)
                lastPublishStateText = "PUBLISHING"
                lastPublishErrorCode = 0
                syncDiagnosticStates("Agora Watch-Party active audio=$wantAudio cam=$wantCam videoAudio=$wantCustomAudio")
            } else {
                isPublishing.set(false)
                lastPublishStateText = "NO_PUBLISH"
                lastPublishErrorCode = 0
                syncDiagnosticStates("Agora Watch-Party standby (receiving)")
            }
            pushTelemetry(forceImmediate = true)
        } catch (e: Throwable) {
            Log.e(TAG, "[AGORA-ERROR] syncWatchPartyPublishingOnMain failed: ${e.message}", e)
            lastPublishStateText = "PUBLISH_EXCEPTION"
            lastPublishErrorCode = -1
            syncDiagnosticStates("syncWatchPartyPublishingOnMain exception: ${e.message}")
            pushTelemetry(forceImmediate = true)
        }
    }

    /**
     * Join Watch Party channel via Agora RTC SDK.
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

        val rawRoom = roomId.trim()
        val cleanRoomId = if (rawRoom.isEmpty()) "" else sanitizeAgoraChannelName(rawRoom)
        val cleanUserId = resolveUnifiedUserId(appCtx, userId, isStealthMode)
        val cleanUserName = if (isStealthMode) "stealth" else userName.trim().ifEmpty { cleanUserId }

        if (cleanRoomId.isEmpty()) {
            Log.e(TAG, "[AGORA-ERROR] joinWatchParty aborted: roomId is empty")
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
            refreshMediaDuckState(appCtx)
        }

        activeRoomType = roomType.trim().ifEmpty { "watch_party" }
        onCallConnected = onConnected
        isWatchPartyMode = true
        isStealthSession = isStealthMode
        currentRoomId = cleanRoomId
        currentSafeUserId = cleanUserId
        currentDisplayName = cleanUserName
        pendingPublishRoomId = cleanRoomId
        pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserId)
        if (loggedInRoomId != cleanRoomId && activeLoginTargetRoomId != cleanRoomId) {
            roomLoginState = RoomLoginState.IDLE
            lastLoginResultText = "INITIALIZING"
            lastLoginErrorCode = 0
        }
        syncDiagnosticStates("joinWatchParty initializing channel=$cleanRoomId")
        pushTelemetry(forceImmediate = true)

        val alreadyActiveForRoom = (activeLoginTargetRoomId == cleanRoomId || loggedInRoomId == cleanRoomId) &&
            roomLoginState != RoomLoginState.IDLE
        if (!alreadyActiveForRoom) {
            RealVoipEngine.ensureWatchPartyAudioReady(appCtx, true)
        }
        agoraEngine?.let { eg ->
            switchOutOfCurrentRoomIfNeeded(eg, cleanRoomId)
        }

        initEngine(appCtx, forWatchParty = true, forVideoCall = false) { success ->
            if (!success || agoraEngine == null) {
                Log.e(TAG, "[AGORA-ERROR] joinWatchParty aborted: Agora init failed")
                lastLoginResultText = "INIT_FAILED"
                lastLoginErrorCode = -1
                syncDiagnosticStates("joinWatchParty INIT_FAILED (engine=${agoraEngine != null})")
                pushTelemetry(forceImmediate = true)
                return@initEngine
            }
            runOnMain {
                try {
                    val engine = agoraEngine ?: return@runOnMain
                    switchOutOfCurrentRoomIfNeeded(engine, cleanRoomId)

                    lastWatchPartyRoomInit = cleanRoomId
                    isWatchPartyMode = true
                    isStealthSession = isStealthMode
                    currentSafeUserId = cleanUserId
                    currentDisplayName = cleanUserName
                    pendingPublishRoomId = cleanRoomId
                    pendingPublishStreamId = buildStreamId(cleanRoomId, cleanUserId)

                    val alreadyJoiningOrJoined = activeLoginTargetRoomId == cleanRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentRoomId = cleanRoomId
                    if (!alreadyJoiningOrJoined) {
                        isSpeakerOn.set(true)
                        applyVoiceAudioSettings(engine, speaker = true)
                    }

                    if (!alreadyJoiningOrJoined) {
                        val wantAudio = !isStealthMode && isWatchPartyAudioOn.get() && hasRecordAudioPermission(appCtx)
                        val wantCam = !isStealthMode && isWatchPartyCameraOn.get() && hasCameraPermission(appCtx)
                        engine.enableLocalAudio(wantAudio)
                        engine.muteLocalAudioStream(!wantAudio)
                        engine.enableLocalVideo(wantCam)
                        engine.muteLocalVideoStream(!wantCam)

                        loginRetryCount = 0
                        isIntentionalLogout = false
                        activeLoginTargetRoomId = cleanRoomId
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "JOINING"
                        lastLoginErrorCode = 0
                        joinChannelWithFreshToken(
                            engine = engine,
                            cleanRoomId = cleanRoomId,
                            cleanUserId = cleanUserId,
                            isWatchParty = true,
                            stealth = isStealthMode,
                            pubAudio = wantAudio,
                            pubVideo = wantCam
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        syncWatchPartyPublishingOnMain(engine)
                        onConnected?.invoke()
                    } else {
                        syncDiagnosticStates("joinWatchParty waiting existing JOINING ($cleanRoomId)")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] joinWatchParty error: ${e.message}", e)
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
     */
    fun startPublishingAudio(context: Context? = null, roomId: String, userId: String) {
        val appCtx = context?.applicationContext ?: context ?: appContextRef
        if (appCtx != null) {
            appContextRef = appCtx
            resolveConfigKeysSnapshot(appCtx)
            RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        }

        val cleanRoomId = if (roomId.trim().isEmpty()) "" else sanitizeAgoraChannelName(roomId)
        val cleanUserId = if (appCtx != null) {
            resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        } else {
            sanitizeAgoraAccount(userId.trim().ifEmpty { currentSafeUserId })
        }
        val streamId = buildStreamId(cleanRoomId.ifEmpty { "empty_room" }, cleanUserId)

        if (cleanRoomId.isEmpty()) {
            lastPublishStateText = "EMPTY_ROOM_ID"
            lastPublishErrorCode = -3
            syncDiagnosticStates("startPublishingAudio aborted: empty roomId")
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

        if (!hasRecordAudioPermission(appCtx)) {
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
        refreshMediaDuckState(appCtx)
        lastPublishStateText = "STARTING_AUDIO"
        syncDiagnosticStates("startPublishingAudio requested stream=$streamId")
        pushTelemetry(forceImmediate = true)

        val startBlock = {
            runOnMain {
                try {
                    val eg = agoraEngine ?: run {
                        lastPublishStateText = "ENGINE_NULL"
                        lastPublishErrorCode = -1
                        syncDiagnosticStates("startPublishingAudio: agoraEngine null")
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

                    if (activeLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = cleanRoomId
                        activeLoginTargetRoomId = cleanRoomId
                        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "JOINING"
                        lastPublishStateText = "WAITING_LOGIN"
                        joinChannelWithFreshToken(
                            engine = eg,
                            cleanRoomId = cleanRoomId,
                            cleanUserId = cleanUserId,
                            isWatchParty = true,
                            stealth = false,
                            pubAudio = true,
                            pubVideo = isWatchPartyCameraOn.get() && hasCameraPermission(appContextRef)
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && loggedInRoomId == cleanRoomId) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        lastPublishStateText = "WAITING_LOGIN"
                        syncDiagnosticStates("startPublishingAudio queued while JOINING")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] startPublishingAudio error: ${e.message}", e)
                    lastPublishStateText = "PUBLISH_EXCEPTION"
                    lastPublishErrorCode = -1
                    syncDiagnosticStates("startPublishingAudio exception: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }

        if ((agoraEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) && appCtx != null) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && agoraEngine != null) {
                    if (isWatchPartyAudioOn.get()) startBlock()
                } else {
                    lastLoginResultText = "INIT_FAILED"
                    lastLoginErrorCode = -1
                    lastPublishStateText = "INIT_FAILED"
                    syncDiagnosticStates("startPublishingAudio initEngine failed")
                    pushTelemetry(forceImmediate = true)
                }
            }
        } else if (agoraEngine == null) {
            lastPublishStateText = "NO_CONTEXT_FOR_INIT"
            lastPublishErrorCode = -1
            syncDiagnosticStates("startPublishingAudio: agoraEngine null & appCtx null")
            pushTelemetry(forceImmediate = true)
        } else {
            startBlock()
        }
    }

    fun startPublishingAudio(roomId: String, userId: String) {
        startPublishingAudio(null, roomId, userId)
    }

    fun stopPublishingAudio() {
        isWatchPartyAudioOn.set(false)
        pendingMicUnmute = false
        isMicMuted.set(true)
        refreshMediaDuckState(appContextRef)
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                } else {
                    engine.muteLocalAudioStream(true)
                    engine.enableLocalAudio(false)
                    engine.updateChannelMediaOptions(
                        buildChannelMediaOptions(
                            isWatchParty = false,
                            stealth = false,
                            pubAudio = false,
                            pubVideo = isCameraOn.get() && hasCameraPermission(appContextRef)
                        )
                    )
                    if (!isCameraOn.get()) isPublishing.set(false)
                    pushTelemetry(forceImmediate = true)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] stopPublishingAudio error: ${e.message}")
            }
        }
    }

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

        val cleanRoomId = if (roomId.trim().isEmpty()) "" else sanitizeAgoraChannelName(roomId)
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
                    val eg = agoraEngine ?: run {
                        lastPublishStateText = "ENGINE_NULL"
                        syncDiagnosticStates("startWatchPartyCamera: agoraEngine null")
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

                    if (activeLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = cleanRoomId
                        activeLoginTargetRoomId = cleanRoomId
                        currentDisplayName = currentDisplayName.ifBlank { cleanUserId }
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "JOINING"
                        joinChannelWithFreshToken(
                            engine = eg,
                            cleanRoomId = cleanRoomId,
                            cleanUserId = cleanUserId,
                            isWatchParty = true,
                            stealth = false,
                            pubAudio = isWatchPartyAudioOn.get() && hasRecordAudioPermission(appContextRef),
                            pubVideo = true
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN && loggedInRoomId == cleanRoomId) {
                        syncWatchPartyPublishingOnMain(eg)
                    } else {
                        syncDiagnosticStates("startWatchPartyCamera queued while JOINING")
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] startWatchPartyCamera error: ${e.message}", e)
                    syncDiagnosticStates("startWatchPartyCamera error: ${e.message}")
                    pushTelemetry(forceImmediate = true)
                }
            }
        }

        if (agoraEngine == null || (initializedForWatchParty == false && loggedInRoomId.isEmpty())) {
            initEngine(appCtx, forWatchParty = true, forVideoCall = false) { ok ->
                if (ok && agoraEngine != null && isWatchPartyCameraOn.get()) {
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

    fun stopWatchPartyCamera() {
        isWatchPartyCameraOn.set(false)
        isCameraOn.set(false)
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                engine.stopPreview()
                engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0))
                attachedLocalSurface = null
                isPreviewActive = false
                engine.enableLocalVideo(false)
                engine.muteLocalVideoStream(true)
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] stopWatchPartyCamera error: ${e.message}")
            }
        }
    }

    fun switchWatchPartyCamera(isFront: Boolean) {
        isFrontCamera.set(isFront)
        runOnMain {
            try {
                agoraEngine?.let { eg ->
                    applyCameraDirection(eg, isFront, forceSwitchIfActive = true)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] switchWatchPartyCamera error: ${e.message}")
            }
        }
    }

    fun ensureAudioPublishingAfterPermission(context: Context, roomId: String, userId: String, muted: Boolean) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        if (!hasRecordAudioPermission(appCtx)) {
            Log.e(TAG, "[ANDROID-PERM] ensureAudioPublishingAfterPermission skipped: RECORD_AUDIO not granted")
            pushTelemetry(forceImmediate = true)
            return
        }
        RealVoipEngine.ensureAudioCaptureStarted(appCtx)
        val cleanRoomId = sanitizeAgoraChannelName(roomId)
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
                    val eg = agoraEngine ?: return@runOnMain
                    if (!hasRecordAudioPermission(appContextRef)) return@runOnMain
                    if (activeLoginTargetRoomId != cleanRoomId || roomLoginState == RoomLoginState.IDLE) {
                        currentRoomId = cleanRoomId
                        activeLoginTargetRoomId = cleanRoomId
                        loggedInRoomId = ""
                        isIntentionalLogout = false
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "JOINING"
                        joinChannelWithFreshToken(
                            engine = eg,
                            cleanRoomId = cleanRoomId,
                            cleanUserId = cleanUserId,
                            isWatchParty = false,
                            stealth = false,
                            pubAudio = !muted,
                            pubVideo = isCameraOn.get() && hasCameraPermission(appContextRef)
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        applyVoiceAudioSettings(eg, isSpeakerOn.get())
                        eg.enableLocalAudio(!muted)
                        eg.muteLocalAudioStream(muted)
                        eg.updateChannelMediaOptions(
                            buildChannelMediaOptions(
                                isWatchParty = false,
                                stealth = false,
                                pubAudio = !muted,
                                pubVideo = isCameraOn.get() && hasCameraPermission(appContextRef)
                            )
                        )
                        isPublishing.set(!muted || isCameraOn.get())
                        pushTelemetry(forceImmediate = true)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] ensureAudioPublishingAfterPermission error: ${e.message}", e)
                }
            }
        }

        if (agoraEngine == null) {
            initEngine(appCtx, forWatchParty = false, forVideoCall = isCurrentCallVideoMode) { ok ->
                if (ok && agoraEngine != null) resumeBlock()
            }
        } else {
            resumeBlock()
        }
    }

    /**
     * Start or join a 1-to-1 voice or video call session via Agora RTC.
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
        val cleanRoomId = sanitizeAgoraChannelName(roomId)
        val cleanUserIdEarly = resolveUnifiedUserId(appCtx, userId, isStealthMode = false)
        val cleanUserNameEarly = userName.trim().ifEmpty { cleanUserIdEarly }
        activeRoomType = "call"
        onCallConnected = onConnected

        isCurrentCallVideoMode = isVideo
        isRemoteVideoOn = false
        isRemoteVideoEnabledState = false
        attachedLocalSurface = null
        attachedRemoteSurface = null
        attachedRemoteUid = 0
        attachedRemoteStreamId = null
        activeRemoteUid = 0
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
        if (loggedInRoomId != cleanRoomId && activeLoginTargetRoomId != cleanRoomId) {
            roomLoginState = RoomLoginState.IDLE
            lastLoginResultText = "INITIALIZING"
        }
        syncDiagnosticStates("startCall initializing room=$cleanRoomId")
        pushTelemetry(forceImmediate = true)

        // Leave any active Watch-Party or older channel BEFORE initEngine so mode recreate (COMMUNICATION) can succeed cleanly
        agoraEngine?.let { eg ->
            switchOutOfCurrentRoomIfNeeded(eg, cleanRoomId)
        }

        initEngine(appCtx, forWatchParty = false, forVideoCall = isVideo) { success ->
            if (!success || agoraEngine == null) {
                Log.e(TAG, "[AGORA-ERROR] startCall failed: Agora init unsuccessful")
                lastLoginResultText = "INIT_FAILED"
                lastLoginErrorCode = -1
                syncDiagnosticStates("startCall INIT_FAILED")
                pushTelemetry(forceImmediate = true)
                onError?.invoke("تعذر الاتصال بخوادم Agora للمكالمات")
                return@initEngine
            }

            runOnMain {
                try {
                    val engine = agoraEngine ?: return@runOnMain
                    switchOutOfCurrentRoomIfNeeded(engine, cleanRoomId)

                    val alreadyInOrJoining = activeLoginTargetRoomId == cleanRoomId &&
                        (roomLoginState == RoomLoginState.LOGGED_IN || roomLoginState == RoomLoginState.LOGGING_IN)

                    currentSafeUserId = cleanUserIdEarly
                    currentDisplayName = cleanUserNameEarly
                    currentRoomId = cleanRoomId

                    val hasAudioPerm = hasRecordAudioPermission(appCtx)
                    val hasCameraPerm = hasCameraPermission(appCtx)

                    applyVoiceAudioSettings(engine, isSpeakerOn.get())

                    val streamId = buildStreamId(cleanRoomId, cleanUserIdEarly)
                    pendingPublishRoomId = cleanRoomId
                    pendingPublishStreamId = streamId
                    pendingMicUnmute = true

                    val enableCam = isVideo && hasCameraPerm
                    try {
                        engine.enableLocalAudio(hasAudioPerm)
                        engine.muteLocalAudioStream(!hasAudioPerm)
                        isMicMuted.set(!hasAudioPerm)

                        if (enableCam) {
                            engine.enableVideo()
                            applyCameraDirection(engine, isFrontCamera.get(), forceSwitchIfActive = false)
                            engine.enableLocalVideo(true)
                            engine.muteLocalVideoStream(false)
                            isCameraOn.set(true)
                            localVideoView?.let { tv -> bindLocalPreviewSafe(engine, tv, isWatchParty = false) }
                        } else {
                            isPreviewActive = false
                            attachedLocalSurface = null
                            isCameraOn.set(false)
                            engine.stopPreview()
                            engine.enableLocalVideo(false)
                            engine.muteLocalVideoStream(true)
                        }
                    } catch (_: Throwable) {}

                    if (!alreadyInOrJoining) {
                        loginRetryCount = 0
                        isIntentionalLogout = false
                        activeLoginTargetRoomId = cleanRoomId
                        roomLoginState = RoomLoginState.LOGGING_IN
                        lastLoginResultText = "JOINING"
                        lastLoginErrorCode = 0
                        joinChannelWithFreshToken(
                            engine = engine,
                            cleanRoomId = cleanRoomId,
                            cleanUserId = cleanUserIdEarly,
                            isWatchParty = false,
                            stealth = false,
                            pubAudio = hasAudioPerm,
                            pubVideo = enableCam
                        )
                    } else if (roomLoginState == RoomLoginState.LOGGED_IN) {
                        engine.updateChannelMediaOptions(
                            buildChannelMediaOptions(
                                isWatchParty = false,
                                stealth = false,
                                pubAudio = hasAudioPerm && !isMicMuted.get(),
                                pubVideo = enableCam
                            )
                        )
                        isPublishing.set(hasAudioPerm || enableCam)
                        pushTelemetry(forceImmediate = true)
                        onConnected?.invoke()
                    }
                    Log.d(TAG, "[AGORA-ROOM] 1-to-1 call initiated: room=$cleanRoomId uid=$cleanUserIdEarly audio=$hasAudioPerm cam=$enableCam outgoing=$isOutgoing")
                } catch (e: Throwable) {
                    Log.e(TAG, "[AGORA-ERROR] Failed to start Agora session: ${e.message}", e)
                    onError?.invoke(e.message ?: "خطأ في بدء جلسة الاتصال")
                }
            }
        }
    }

    fun setMicrophoneMute(muted: Boolean) {
        isMicMuted.set(muted)
        pendingMicUnmute = !muted
        if (isWatchPartyMode) {
            isWatchPartyAudioOn.set(!muted)
        }
        runOnMain {
            try {
                agoraEngine?.let { engine ->
                    val allowMic = !muted && hasRecordAudioPermission(appContextRef)
                    engine.enableLocalAudio(allowMic)
                    engine.muteLocalAudioStream(!allowMic)
                    if (isWatchPartyMode) {
                        syncWatchPartyPublishingOnMain(engine)
                    } else {
                        engine.updateChannelMediaOptions(
                            buildChannelMediaOptions(
                                isWatchParty = false,
                                stealth = false,
                                pubAudio = allowMic,
                                pubVideo = isCameraOn.get() && hasCameraPermission(appContextRef)
                            )
                        )
                        isPublishing.set(allowMic || isCameraOn.get())
                        lastPublishStateText = if (isPublishing.get()) "PUBLISHING" else "MUTED"
                        pushTelemetry(forceImmediate = true)
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] setMicrophoneMute error: ${e.message}")
            }
        }
    }

    fun setSpeakerEnabled(context: Context, enabled: Boolean) {
        isSpeakerOn.set(enabled)
        if (!isWatchPartyMode && RealVoipEngine.isSessionActive()) {
            RealVoipEngine.syncRouteOnlyAsync(context, enabled)
        }
        runOnMain {
            try {
                agoraEngine?.let { engine ->
                    engine.setDefaultAudioRoutetoSpeakerphone(enabled)
                    engine.setEnableSpeakerphone(enabled)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] setSpeakerEnabled error: ${e.message}")
            }
        }
    }

    fun setCameraEnabled(enabled: Boolean) {
        isCameraOn.set(enabled)
        if (isWatchPartyMode) {
            isWatchPartyCameraOn.set(enabled)
        }
        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                if (isWatchPartyMode) {
                    syncWatchPartyPublishingOnMain(engine)
                } else {
                    val allowCam = enabled && hasCameraPermission(appContextRef)
                    if (allowCam) {
                        applyCameraDirection(engine, isFrontCamera.get(), forceSwitchIfActive = false)
                        engine.enableVideo()
                        engine.enableLocalVideo(true)
                        engine.muteLocalVideoStream(false)
                        localVideoView?.let { tv -> bindLocalPreviewSafe(engine, tv, isWatchParty = false) }
                    } else {
                        isPreviewActive = false
                        attachedLocalSurface = null
                        engine.stopPreview()
                        engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0))
                        engine.enableLocalVideo(false)
                        engine.muteLocalVideoStream(true)
                    }
                    engine.updateChannelMediaOptions(
                        buildChannelMediaOptions(
                            isWatchParty = false,
                            stealth = false,
                            pubAudio = !isMicMuted.get() && hasRecordAudioPermission(appContextRef),
                            pubVideo = allowCam
                        )
                    )
                    isPublishing.set(!isMicMuted.get() || allowCam)
                    pushTelemetry(forceImmediate = true)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "[AGORA-ERROR] setCameraEnabled error: ${e.message}", e)
            }
        }
    }

    fun switchCamera() {
        val next = !isFrontCamera.get()
        isFrontCamera.set(next)
        runOnMain {
            try {
                agoraEngine?.let { eg ->
                    applyCameraDirection(eg, next, forceSwitchIfActive = true)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] switchCamera error: ${e.message}")
            }
        }
    }

    fun setAudioProcessingOptions(ans: Boolean, aec: Boolean, agc: Boolean) {
        ansEnabled.set(ans)
        aecEnabled.set(aec)
        agcEnabled.set(agc)
        runOnMain {
            try {
                agoraEngine?.let { applyAggressiveVoiceIsolationParams(it) }
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] setAudioProcessingOptions error: ${e.message}")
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
                val engine = agoraEngine ?: return@runOnMain
                val targetUid = findRemoteUidForUser(userId) ?: return@runOnMain
                engine.muteRemoteAudioStream(targetUid, muted)
                engine.adjustUserPlaybackSignalVolume(targetUid, if (muted) 0 else 100)
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] setRemoteUserAudioMuted error: ${e.message}")
            }
        }
    }

    fun endCall(context: Context? = null, roomId: String = currentRoomId) {
        val requestedRoom = if (roomId.isBlank()) "" else sanitizeAgoraChannelName(roomId)
        val activeRoom = currentRoomId.ifEmpty { loggedInRoomId }
        // CRITICAL: Never allow an old screen's onDispose (e.g. YouTube room) to terminate a DIFFERENT live VoIP call!
        if (requestedRoom.isNotEmpty() && activeRoom.isNotEmpty() && requestedRoom != activeRoom) {
            Log.d(TAG, "[AGORA-ROOM] Ignoring endCall for stale room=$requestedRoom while activeRoom=$activeRoom")
            return
        }

        onCallConnected = null
        onCallDisconnected = null
        onRemoteUserJoined = null
        onRemoteUserLeft = null
        onRemoteStreamActiveChanged = null
        onRemoteVideoEnabledChanged = null
        onRemoteCameraStreamChanged = null

        val targetRoom = when {
            currentRoomId.isNotEmpty() -> currentRoomId
            loggedInRoomId.isNotEmpty() -> loggedInRoomId
            else -> requestedRoom
        }
        val wasPublishing = isPublishing.getAndSet(false)
        val prevRemoteCount = remoteActiveUids.size

        sessionTokenId++
        isIntentionalLogout = true
        if (targetRoom.isNotEmpty()) {
            pendingIntentionalLeaveChannels.add(targetRoom)
        }
        destroyCustomVideoAudioTrack(agoraEngine)
        pendingMicUnmute = false
        pendingPublishStreamId = null
        pendingPublishRoomId = null
        isWatchPartyAudioOn.set(false)
        isWatchPartyCameraOn.set(false)
        isWatchPartyMode = false
        lastWatchPartyRoomInit = ""
        isStealthSession = false
        refreshMediaDuckState(appContextRef)
        isCurrentCallVideoMode = false
        isRemoteVideoOn = false
        isRemoteVideoEnabledState = false
        isPreviewActive = false
        isMicMuted.set(false)
        isCameraOn.set(false)
        isSpeakerOn.set(true)
        activeRemoteUid = 0
        attachedRemoteUid = 0
        activeRemoteStreamId = null
        attachedLocalSurface = null
        attachedRemoteSurface = null
        attachedRemoteStreamId = null
        remoteActiveUids.clear()
        remoteUidToUser.clear()
        remoteUserToUid.clear()
        remoteUserStreams.clear()
        remoteStreamToUser.clear()
        mutedRemoteUsers.clear()
        watchPartyRemoteViews.clear()
        watchPartyBoundViews.clear()
        remoteCameraOpenUids.clear()
        remoteCameraOpenKeys.clear()
        remoteVideoReadyUids.clear()
        remoteVideoReadyKeys.clear()
        remoteVideoResolutions.clear()
        watchPartyLocalView = null
        localVideoView = null
        remoteVideoView = null
        currentRoomId = ""
        loggedInRoomId = ""
        activeLoginTargetRoomId = ""
        currentSafeUserId = ""
        currentDisplayName = ""
        activeTokenChannelId = ""
        activeTokenUserAccount = ""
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

        if (targetRoom.isEmpty() && !wasPublishing && prevRemoteCount == 0) {
            return
        }

        runOnMain {
            try {
                val engine = agoraEngine ?: return@runOnMain
                try { engine.stopPreview() } catch (_: Throwable) {}
                try { engine.setupLocalVideo(VideoCanvas(null, VideoCanvas.RENDER_MODE_FIT, 0)) } catch (_: Throwable) {}
                try { engine.enableLocalVideo(false) } catch (_: Throwable) {}
                try { engine.muteLocalVideoStream(true) } catch (_: Throwable) {}
                try { engine.enableLocalAudio(false) } catch (_: Throwable) {}
                try { engine.muteLocalAudioStream(true) } catch (_: Throwable) {}
                if (targetRoom.isNotEmpty()) {
                    try { engine.leaveChannel() } catch (_: Throwable) {}
                }
                Log.d(TAG, "[AGORA-ROOM] endCall cleaned up room=$targetRoom")
            } catch (e: Throwable) {
                Log.w(TAG, "[AGORA-ERROR] Error leaving Agora channel: ${e.message}")
            }
        }
    }
}
