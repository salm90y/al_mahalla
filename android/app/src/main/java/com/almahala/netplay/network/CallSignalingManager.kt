package com.almahala.netplay.network

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.CallActivity
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.UserManager
import com.almahala.netplay.ui.compose.CallHistoryManager
import com.almahala.netplay.ui.compose.CallStatus
import com.almahala.netplay.ui.compose.IncomingCallData
import com.almahala.netplay.ui.compose.RealCallRecord
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

enum class CallState {
    IDLE,
    OUTGOING,
    RINGING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ENDED,
    REJECTED,
    BUSY,
    TIMEOUT,
    FAILED;

    companion object {
        val DECLINED get() = REJECTED
        val NO_ANSWER get() = TIMEOUT
    }
}

data class ActiveCallSession(
    val roomId: String,
    val targetUserId: String,
    val targetUserName: String,
    val targetUserAvatar: String,
    val isVideo: Boolean,
    val isOutgoing: Boolean,
    val startTimeMs: Long = System.currentTimeMillis()
)

object CallSignalingManager {
    private const val TAG = "CallSignalingManager"
    private const val NOTIFICATION_CHANNEL_ID = "almahalla_calls_channel_v3"
    private const val NOTIFICATION_SILENT_CHANNEL_ID = "almahalla_calls_silent_v2"
    private const val CALL_NOTIFICATION_ID = 998811

    // Observable states for Jetpack Compose
    var currentSession by mutableStateOf<ActiveCallSession?>(null)
    var callState by mutableStateOf<CallState>(CallState.IDLE)
    var callDurationSeconds by mutableIntStateOf(0)
    var isMuted by mutableStateOf(false)
    var isSpeakerOn by mutableStateOf(false)
    var isCameraOn by mutableStateOf(false)
    var endCallNoticeMessage by mutableStateOf("")
    var isZegoConnected by mutableStateOf(false)
    var zegoConnectNotice by mutableStateOf("")

    // App-wide Incoming Call Alert State
    var globalIncomingCall by mutableStateOf<IncomingCallData?>(null)
    var dismissedCallIds by mutableStateOf(setOf<String>())
    private val handledCallActions = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val launchedIncomingActivityRooms = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val endedCallRooms = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var consecutiveEmptyIncomingCount: Int = 0
    @Volatile private var lastIncomingDetectedAtMs: Long = 0L

    private var toneGenerator: ToneGenerator? = null
    private var ringbackTrack: AudioTrack? = null
    private val toneLock = Any()
    private val ringLock = Any()
    private val isEndingCall = AtomicBoolean(false)
    private val isPollingStatus = AtomicBoolean(false)
    private val isCheckingIncoming = AtomicBoolean(false)
    private var lastCheckStartMs: Long = 0L
    private var ringbackJob: Job? = null
    private var reinforcementJob: Job? = null
    private var durationJob: Job? = null
    private var signalingJob: Job? = null
    private var timeoutJob: Job? = null
    private var globalWatcherJob: Job? = null
    private var incomingRingtone: Ringtone? = null
    private var incomingMediaPlayer: MediaPlayer? = null
    private var ringAudioFocusRequest: Any? = null
    private var vibrator: Vibrator? = null
    @Volatile private var activeRingingRoomId: String? = null

    private fun isTerminalCallState(state: CallState): Boolean {
        return state == CallState.IDLE ||
            state == CallState.ENDED ||
            state == CallState.REJECTED ||
            state == CallState.BUSY ||
            state == CallState.TIMEOUT ||
            state == CallState.FAILED
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    fun isCallDismissed(roomId: String): Boolean {
        if (roomId.isBlank()) return false
        if (dismissedCallIds.contains(roomId)) return true
        val endedAt = endedCallRooms[roomId] ?: return false
        return (System.currentTimeMillis() - endedAt) < 180_000L
    }

    private fun markRoomEnded(roomId: String?) {
        if (roomId.isNullOrBlank()) return
        endedCallRooms[roomId] = System.currentTimeMillis()
        dismissedCallIds = dismissedCallIds + roomId
        if (globalIncomingCall?.callRoomId == roomId) {
            globalIncomingCall = null
        }
    }

    fun markIncomingHandledFromRemote(context: Context, roomId: String?) {
        if (roomId.isNullOrBlank()) return
        markRoomEnded(roomId)
        stopAllSounds(context)
        dismissCallNotification(context)
    }

    fun presentIncomingCallFromChat(context: Context, incData: IncomingCallData) {
        val appCtx = context.applicationContext ?: context
        val roomId = incData.callRoomId
        val activeConnected = CallActivity.isCallActive && !CallActivity.isRingingOnly
        if (roomId.isBlank() || activeConnected || isCallDismissed(roomId) || currentSession?.roomId == roomId) return
        val rawAgeMs = CloudflareClient.estimatedServerNowMs() - incData.timestamp
        val ageMs = if (rawAgeMs < -30_000L) 0L else rawAgeMs
        if (ageMs > 60_000L) return
        handleIncomingCallDetected(appCtx, incData)
    }

    private fun handleIncomingCallDetected(appCtx: Context, incData: IncomingCallData) {
        val roomId = incData.callRoomId
        val activeConnected = CallActivity.isCallActive && !CallActivity.isRingingOnly
        val hasLiveSession = currentSession != null && !isTerminalCallState(callState)
        if (roomId.isBlank() || activeConnected || hasLiveSession || isCallDismissed(roomId) || currentSession?.roomId == roomId) return
        if (CloudflareClient.isSelfUserIdentifier(appCtx, incData.callerId, incData.callerName)) {
            return
        }
        consecutiveEmptyIncomingCount = 0
        val normalizedInitial = CloudflareClient.normalizeAvatarUrl(appCtx, incData.callerAvatar)
            .ifBlank { CloudflareClient.getCachedUserAvatar(appCtx, incData.callerId, incData.callerName) }
        val enrichedData = if (normalizedInitial != incData.callerAvatar) {
            incData.copy(callerAvatar = normalizedInitial)
        } else incData
        if (globalIncomingCall?.callRoomId != roomId) {
            lastIncomingDetectedAtMs = System.currentTimeMillis()
            globalIncomingCall = enrichedData
            if (normalizedInitial.isBlank() && (incData.callerId.isNotBlank() || incData.callerName.isNotBlank())) {
                CloudflareClient.fetchUserAvatarAndStatus(appCtx, incData.callerId, incData.callerName) { fetchedAvatar, _ ->
                    if (fetchedAvatar.isNotBlank() && globalIncomingCall?.callRoomId == roomId) {
                        globalIncomingCall = globalIncomingCall?.copy(callerAvatar = fetchedAvatar)
                    }
                }
            }
            startRecipientRingtone(appCtx, roomId)
            showIncomingCallNotification(appCtx, enrichedData)
            sendRingingAck(appCtx, enrichedData.callerId, roomId, enrichedData.isVideo)

            // If user is not actively on DashboardActivity (e.g. locked screen, game room, or background),
            // wake CallActivity directly in ringing mode in addition to fullScreenIntent notification.
            if (!DashboardActivity.isInForeground && !CallActivity.isCallActive && launchedIncomingActivityRooms.add(roomId)) {
                try {
                    val wakeIntent = Intent(appCtx, CallActivity::class.java).apply {
                        action = "com.almahala.netplay.WAKE_INCOMING_$roomId"
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        putExtra("callID", roomId)
                        putExtra("isVideo", enrichedData.isVideo)
                        putExtra("isIncoming", true)
                        putExtra("showIncomingUi", true)
                        putExtra("autoAccept", false)
                        putExtra("targetUserId", enrichedData.callerId)
                        putExtra("targetUserName", enrichedData.callerName)
                        putExtra("targetUserAvatar", enrichedData.callerAvatar)
                    }
                    appCtx.startActivity(wakeIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Direct wake startActivity skipped (relying on fullScreenIntent notification): ${e.message}")
                }
            }
        } else {
            if (normalizedInitial.isNotBlank() && globalIncomingCall?.callerAvatar.isNullOrBlank()) {
                globalIncomingCall = globalIncomingCall?.copy(callerAvatar = normalizedInitial)
            }
            ensureRecipientRingtonePlaying(appCtx)
        }
    }

    /**
     * Single deduplicated incoming-call check usable from both ForegroundService and Activity watcher.
     */
    fun pollIncomingCallOnce(context: Context) {
        val appCtx = context.applicationContext ?: context
        val myUser = UserManager.getCurrentUser(appCtx)
        val hasToken = !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        val myId = myUser?.username ?: CloudflareClient.getCurrentUserId(appCtx)
        val hasIdentity = hasToken || (myId.isNotBlank() && myId != "user_me")
        val activeConnected = CallActivity.isCallActive && !CallActivity.isRingingOnly
        if (!hasIdentity || activeConnected) return

        val nowMs = System.currentTimeMillis()
        if (isCheckingIncoming.get() && (nowMs - lastCheckStartMs > 12_000L)) {
            isCheckingIncoming.set(false)
        }
        if (!isCheckingIncoming.compareAndSet(false, true)) return
        lastCheckStartMs = nowMs

        try {
            CloudflareClient.checkIncomingCallDetailed(appCtx) { callObj, confirmedEmpty ->
                isCheckingIncoming.set(false)
                if (callObj != null) {
                    consecutiveEmptyIncomingCount = 0
                    val roomId = callObj.optString("room_id", "")
                    val callerId = callObj.optString("caller_id", "")
                    val callerName = callObj.optString("caller_name", callerId).ifBlank { "مستخدم" }
                    val callerAvatar = CloudflareClient.normalizeAvatarUrl(appCtx, callObj.optString("caller_avatar", ""))
                    val isVideo = callObj.optBoolean("is_video", false)
                    val createdAt = callObj.optLong("created_at", CloudflareClient.estimatedServerNowMs())
                    val rawAgeMs = CloudflareClient.estimatedServerNowMs() - createdAt
                    val ageMs = if (rawAgeMs < -30_000L) 0L else rawAgeMs

                    if (roomId.isNotEmpty() && !isCallDismissed(roomId) && ageMs < 60_000L) {
                        val incData = IncomingCallData(
                            callerId = callerId,
                            callerName = callerName,
                            callerAvatar = callerAvatar,
                            callRoomId = roomId,
                            isVideo = isVideo,
                            timestamp = createdAt
                        )
                        handleIncomingCallDetected(appCtx, incData)
                    }
                } else if (confirmedEmpty) {
                    val activeInc = globalIncomingCall
                    if (activeInc != null && (!CallActivity.isCallActive || CallActivity.isRingingOnly)) {
                        consecutiveEmptyIncomingCount++
                        val elapsedSinceShown = System.currentTimeMillis() - lastIncomingDetectedAtMs
                        if (consecutiveEmptyIncomingCount >= 3 && elapsedSinceShown > 3_500L) {
                            CloudflareClient.getCallStatus(appCtx, activeInc.callRoomId) { st ->
                                val callAge = System.currentTimeMillis() - activeInc.timestamp
                                if (st == "ended" || st == "declined" || st == "connected") {
                                    markRoomEnded(activeInc.callRoomId)
                                    stopAllSounds(appCtx)
                                    dismissCallNotification(appCtx)
                                    consecutiveEmptyIncomingCount = 0
                                } else if (callAge > 55_000L) {
                                    globalIncomingCall = null
                                    stopAllSounds(appCtx)
                                    dismissCallNotification(appCtx)
                                    consecutiveEmptyIncomingCount = 0
                                } else {
                                    // Status is still calling/ringing; keep ringing without auto-hanging up
                                    consecutiveEmptyIncomingCount = 0
                                }
                            }
                        }
                    } else {
                        consecutiveEmptyIncomingCount = 0
                    }
                }
            }
        } catch (e: Exception) {
            isCheckingIncoming.set(false)
            Log.w(TAG, "pollIncomingCallOnce error: ${e.message}")
        }
    }

    /**
     * Start Global Incoming Call Watcher across the entire application
     */
    fun startGlobalIncomingCallWatcher(context: Context) {
        val appCtx = context.applicationContext ?: context
        createCallNotificationChannel(appCtx)
        MessageNotificationHelper.ensureMessageChannel(appCtx)
        MessageNotificationHelper.cancelLegacyMonitorNotification(appCtx)
        IncomingCallMonitorService.start(appCtx)

        CloudflareClient.startUserInboxWebSocket(appCtx) { eventType, _ ->
            scope.launch(Dispatchers.IO) {
                when (eventType) {
                    "inbox_incoming_call", "inbox_call_update" -> {
                        pollIncomingCallOnce(appCtx)
                    }
                    "inbox_new_message" -> {
                        MessageNotificationHelper.checkNewIncomingMessagesAndNotify(appCtx)
                    }
                    "inbox_room_invite" -> {
                        MessageNotificationHelper.checkNewIncomingMessagesAndNotify(appCtx)
                    }
                }
            }
        }

        if (globalWatcherJob != null && globalWatcherJob?.isActive == true) {
            pollIncomingCallOnce(appCtx)
            return
        }

        globalWatcherJob = scope.launch(Dispatchers.IO) {
            var tick = 0
            while (isActive) {
                try {
                    pollIncomingCallOnce(appCtx)
                    if (tick % 3 == 0) {
                        MessageNotificationHelper.checkNewIncomingMessagesAndNotify(appCtx)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Watcher error: ${e.message}")
                }
                tick++
                delay(if (globalIncomingCall != null) 1800L else 5000L)
            }
        }
    }

    /**
     * Start an outgoing call (Caller side)
     */
    fun startOutgoingCall(
        context: Context,
        targetUserId: String,
        targetUserName: String,
        targetUserAvatar: String,
        isVideo: Boolean,
        roomId: String = "call_${System.currentTimeMillis()}"
    ) {
        val appCtx = context.applicationContext ?: context
        val resolvedTargetId = CloudflareClient.resolveCallTargetId(appCtx, targetUserId, targetUserName).ifBlank { targetUserId }
        if (CloudflareClient.isSelfUserIdentifier(appCtx, targetUserId, targetUserName) ||
            CloudflareClient.isSelfUserIdentifier(appCtx, resolvedTargetId, targetUserName)
        ) {
            try {
                Toast.makeText(appCtx, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
            if (currentSession == null) {
                resetCallState()
            }
            return
        }
        val existing = currentSession
        if (existing != null && !isEndingCall.get() && !isTerminalCallState(callState)) {
            if (existing.roomId == roomId) {
                return
            }
            Log.w(TAG, "Ignoring duplicate startOutgoingCall($roomId) while active session ${existing.roomId} is $callState")
            return
        }

        isEndingCall.set(false)
        stopAllSounds(appCtx)
        timeoutJob?.cancel()
        timeoutJob = null
        reinforcementJob?.cancel()
        reinforcementJob = null
        globalIncomingCall = null

        val cleanAvatar = CloudflareClient.normalizeAvatarUrl(appCtx, targetUserAvatar)
            .ifBlank { CloudflareClient.getCachedUserAvatar(appCtx, resolvedTargetId, targetUserName) }
        val session = ActiveCallSession(
            roomId = roomId,
            targetUserId = resolvedTargetId,
            targetUserName = targetUserName,
            targetUserAvatar = cleanAvatar,
            isVideo = isVideo,
            isOutgoing = true
        )
        currentSession = session
        callState = CallState.OUTGOING
        callDurationSeconds = 0
        isMuted = false
        isSpeakerOn = isVideo
        isCameraOn = isVideo
        endCallNoticeMessage = ""
        isZegoConnected = false
        zegoConnectNotice = ""

        // Check target online status & hydrate avatar: If target is online, quickly switch to RINGING
        CloudflareClient.fetchUserAvatarAndStatus(appCtx, resolvedTargetId, targetUserName) { fetchedAvatar, isOnline ->
            if (fetchedAvatar.isNotBlank() && currentSession?.roomId == roomId) {
                currentSession = currentSession?.copy(targetUserAvatar = fetchedAvatar)
            }
            if (isOnline && (callState == CallState.OUTGOING || callState == CallState.CONNECTING)) {
                callState = CallState.RINGING
            }
        }

        // Start Caller Ringback Tone (نغمة انتظار / رنين للمتصل)
        startCallerRingbackTone(appCtx)

        val myUser = UserManager.getCurrentUser(appCtx)
        val myId = CloudflareClient.getCurrentUserId(appCtx)
        val myName = myUser?.fullName?.ifEmpty { myUser.username } ?: CloudflareClient.getCurrentUsername(appCtx)
        val myAvatar = CloudflareClient.normalizeAvatarUrl(appCtx, myUser?.avatarUrl)
            .ifBlank { CloudflareClient.getCachedUserAvatar(appCtx, myId, myName) }

        // Send real-time call signal with automatic fallback resolution & reinforcement ping
        CloudflareClient.sendCallSignal(
            context = appCtx,
            callerId = myId,
            callerName = myName,
            callerAvatar = myAvatar,
            receiverId = resolvedTargetId,
            roomId = roomId,
            isVideo = isVideo,
            signalType = "call_init",
            extraInfo = targetUserName
        ) { signalSent ->
            if (!signalSent && !isEndingCall.get() && currentSession?.roomId == roomId) {
                if (CloudflareClient.lastCallSignalForbidden) {
                    try {
                        Toast.makeText(appCtx, "يجب قبول طلب الصداقة أولاً لإجراء مكالمة", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {}
                    endCallWithReason(appCtx, CallState.FAILED, "يجب قبول طلب الصداقة أولاً")
                    return@sendCallSignal
                }
                CloudflareClient.resolveTargetUserIdentity(appCtx, resolvedTargetId, targetUserName) { srvId, srvUsername, _, _ ->
                    val fallbackReceiver = srvId.ifBlank { srvUsername }.ifBlank { targetUserName }
                    if (fallbackReceiver.isNotBlank() && !isEndingCall.get() && currentSession?.roomId == roomId) {
                        CloudflareClient.sendCallSignal(
                            context = appCtx,
                            callerId = myId,
                            callerName = myName,
                            callerAvatar = myAvatar,
                            receiverId = fallbackReceiver,
                            roomId = roomId,
                            isVideo = isVideo,
                            signalType = "call_init",
                            extraInfo = targetUserName
                        ) { retryOk ->
                            if (!retryOk && !isEndingCall.get() && currentSession?.roomId == roomId) {
                                val errMsg = if (CloudflareClient.lastCallSignalForbidden) {
                                    "يجب قبول طلب الصداقة أولاً لإجراء مكالمة"
                                } else {
                                    "تعذر إرسال إشارة الاتصال، تحقق من الشبكة"
                                }
                                val reasonMsg = if (CloudflareClient.lastCallSignalForbidden) {
                                    "يجب قبول طلب الصداقة أولاً"
                                } else {
                                    "تعذر الوصول للطرف الآخر"
                                }
                                try {
                                    Toast.makeText(appCtx, errMsg, Toast.LENGTH_SHORT).show()
                                } catch (_: Exception) {}
                                endCallWithReason(appCtx, CallState.FAILED, reasonMsg)
                            }
                        }
                    } else if (!isEndingCall.get() && currentSession?.roomId == roomId) {
                        endCallWithReason(appCtx, CallState.FAILED, "تعذر الوصول للطرف الآخر")
                    }
                }
            }
        }

        // Only send fallback identity signal if the first call_init failed
        reinforcementJob?.cancel()
        reinforcementJob = null

        // Start signaling poll loop
        startSignalingPoller(appCtx, roomId, resolvedTargetId, isOutgoing = true)

        // Start VoIP Audio Focus & Zego Audio/Video Call Engine cleanly
        RealVoipEngine.startVoipSession(
            context = appCtx,
            roomId = roomId,
            isOutgoing = true,
            speakerOn = isSpeakerOn
        )
        ZegoCallManager.onRemoteUserJoined = { _ ->
            scope.launch(Dispatchers.Main) {
                if (callState != CallState.CONNECTED && !isEndingCall.get()) {
                    timeoutJob?.cancel()
                    reinforcementJob?.cancel()
                    stopAllSounds(appCtx)
                    callState = CallState.CONNECTED
                    startLiveCallTimer()
                    RealVoipEngine.ensureAudioCaptureStarted(appCtx)
                    ZegoCallManager.setSpeakerEnabled(appCtx, isSpeakerOn)
                }
            }
        }
        ZegoCallManager.onRemoteUserLeft = { _ ->
            scope.launch(Dispatchers.IO) {
                delay(900)
                if (!isEndingCall.get() && currentSession?.roomId == roomId && callState == CallState.CONNECTED) {
                    CloudflareClient.getCallStatus(context, roomId) { st ->
                        if (!isEndingCall.get() && (st == "ended" || st == "declined")) {
                            endCallWithReason(context, CallState.ENDED, "انتهت المكالمة")
                        }
                    }
                }
            }
        }

        ZegoCallManager.startCall(
            context = context,
            roomId = roomId,
            userId = myId,
            userName = myName,
            isVideo = isVideo,
            isOutgoing = true,
            onConnected = {
                isZegoConnected = true
                zegoConnectNotice = "Zego Connect • تم الاتصال"
                try {
                    Toast.makeText(context.applicationContext, "Zego Connect • تم الاتصال", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {}
                RealVoipEngine.ensureAudioCaptureStarted(appCtx)
                ZegoCallManager.setMicrophoneMute(isMuted)
                ZegoCallManager.setSpeakerEnabled(appCtx, isSpeakerOn)
            },
            onError = { msg ->
                Log.w(TAG, "Zego startCall error notice: $msg")
            }
        )

        // Set call timeout (40 seconds for no-answer)
        timeoutJob = scope.launch {
            delay(40000)
            if (!isEndingCall.get() && (callState == CallState.OUTGOING || callState == CallState.CONNECTING || callState == CallState.RINGING)) {
                endCallWithReason(context, CallState.TIMEOUT, "لا يوجد رد")
            }
        }
    }

    /**
     * Answer an incoming call (Recipient side)
     */
    fun acceptIncomingCall(
        context: Context,
        callerId: String,
        callerName: String,
        callerAvatar: String,
        roomId: String,
        isVideo: Boolean
    ) {
        val actionKey = "accept_$roomId"
        if (!handledCallActions.add(actionKey) || (currentSession?.roomId == roomId && callState == CallState.CONNECTED)) {
            return
        }

        isEndingCall.set(false)
        timeoutJob?.cancel()
        timeoutJob = null
        stopAllSounds(context)
        dismissCallNotification(context)
        globalIncomingCall = null
        if (com.almahala.netplay.AppSettingsManager.isVibrateAnswer(context)) {
            com.almahala.netplay.AppSettingsManager.vibrate(context, "قصير")
        }

        val cleanAvatar = CloudflareClient.normalizeAvatarUrl(context, callerAvatar)
            .ifBlank { CloudflareClient.getCachedUserAvatar(context, callerId, callerName) }
        val session = ActiveCallSession(
            roomId = roomId,
            targetUserId = callerId,
            targetUserName = callerName,
            targetUserAvatar = cleanAvatar,
            isVideo = isVideo,
            isOutgoing = false
        )
        currentSession = session
        callState = CallState.CONNECTED
        callDurationSeconds = 0
        isMuted = false
        isSpeakerOn = isVideo
        isCameraOn = isVideo
        endCallNoticeMessage = ""
        isZegoConnected = false
        zegoConnectNotice = ""

        if (cleanAvatar.isBlank() && (callerId.isNotBlank() || callerName.isNotBlank())) {
            CloudflareClient.fetchUserAvatarAndStatus(context, callerId, callerName) { fetchedAvatar, _ ->
                if (fetchedAvatar.isNotBlank() && currentSession?.roomId == roomId) {
                    currentSession = currentSession?.copy(targetUserAvatar = fetchedAvatar)
                }
            }
        }

        // Start Zego Call Session safely
        ZegoCallManager.onRemoteUserJoined = { remoteId ->
            Log.d(TAG, "[ZEGO-PLAY] Remote user joined 1-to-1 call: $remoteId")
            scope.launch(Dispatchers.Main) {
                if (!isEndingCall.get()) {
                    stopAllSounds(context)
                    if (callState != CallState.CONNECTED) {
                        callState = CallState.CONNECTED
                        startLiveCallTimer()
                    }
                    RealVoipEngine.ensureAudioCaptureStarted(context.applicationContext)
                    ZegoCallManager.setSpeakerEnabled(context.applicationContext, isSpeakerOn)
                }
            }
        }
        ZegoCallManager.onRemoteUserLeft = { _ ->
            scope.launch(Dispatchers.IO) {
                delay(900)
                if (!isEndingCall.get() && currentSession?.roomId == roomId && callState == CallState.CONNECTED) {
                    CloudflareClient.getCallStatus(context, roomId) { st ->
                        if (!isEndingCall.get() && (st == "ended" || st == "declined")) {
                            endCallWithReason(context, CallState.ENDED, "انتهت المكالمة")
                        }
                    }
                }
            }
        }

        // Start Real VoIP Audio Engine BEFORE ZegoCallManager joins room
        RealVoipEngine.startVoipSession(
            context = context,
            roomId = roomId,
            isOutgoing = false,
            speakerOn = isVideo
        )

        val myUserId = CloudflareClient.getCurrentUserId(context)
        val myUserName = UserManager.getCurrentUser(context)?.username ?: CloudflareClient.getCurrentUsername(context)
        ZegoCallManager.startCall(
            context = context,
            roomId = roomId,
            userId = myUserId,
            userName = myUserName,
            isVideo = isVideo,
            isOutgoing = false,
            onConnected = {
                if (!isEndingCall.get()) {
                    callState = CallState.CONNECTED
                    isZegoConnected = true
                    zegoConnectNotice = "Zego Connect • تم الاتصال"
                    try {
                        Toast.makeText(context.applicationContext, "Zego Connect • تم الاتصال", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {}
                    RealVoipEngine.ensureAudioCaptureStarted(context.applicationContext)
                    ZegoCallManager.setMicrophoneMute(isMuted)
                    ZegoCallManager.setSpeakerEnabled(context.applicationContext, isSpeakerOn)
                }
            },
            onError = { msg ->
                Log.e(TAG, "[ZEGO-ERROR] Zego acceptIncomingCall error: $msg")
            }
        )

        // Send acceptance signal to caller
        CloudflareClient.respondToCall(context, roomId, "accept")
        val myAcceptAvatar = CloudflareClient.normalizeAvatarUrl(context, UserManager.getCurrentUser(context)?.avatarUrl)
            .ifBlank { CloudflareClient.getCachedUserAvatar(context, myUserId, myUserName) }
        CloudflareClient.sendCallSignal(
            context = context,
            callerId = myUserId,
            callerName = myUserName,
            callerAvatar = myAcceptAvatar,
            receiverId = callerId,
            roomId = roomId,
            isVideo = isVideo,
            signalType = "call_accepted"
        )

        // Start live duration counter only when CONNECTED!
        startLiveCallTimer()

        // Start signaling poller to listen for call_ended
        startSignalingPoller(context.applicationContext, roomId, callerId, isOutgoing = false)
    }

    /**
     * Decline an incoming call
     */
    fun declineIncomingCall(
        context: Context,
        callerId: String,
        roomId: String,
        isVideo: Boolean
    ) {
        val actionKey = "decline_$roomId"
        if (!handledCallActions.add(actionKey)) return

        markRoomEnded(roomId)
        reinforcementJob?.cancel()
        reinforcementJob = null
        stopAllSounds(context)
        dismissCallNotification(context)
        globalIncomingCall = null

        ZegoCallManager.endCall(context, roomId)
        RealVoipEngine.stopVoipSession(context, roomId)

        CloudflareClient.respondToCall(context, roomId, "decline")
        CloudflareClient.sendCallSignal(
            context = context,
            callerId = CloudflareClient.getCurrentUserId(context),
            callerName = UserManager.getCurrentUser(context)?.username ?: "user",
            callerAvatar = "",
            receiverId = callerId,
            roomId = roomId,
            isVideo = isVideo,
            signalType = "call_declined"
        )

        // Log missed/declined call
        logCallRecord(context, callerId, "مكالمة واردة مرفوضة", isVideo, CallStatus.MISSED)
        resetCallState(roomId)
    }

    /**
     * Acknowledge incoming call and notify caller that device is ringing (via /calls/respond only, never creating an incoming_call loop)
     */
    fun sendRingingAck(context: Context, callerId: String, roomId: String, isVideo: Boolean) {
        CloudflareClient.respondToCall(context, roomId, "ringing")
    }

    /**
     * End active call normally
     */
    fun endCall(context: Context, onComplete: (() -> Unit)? = null) {
        if (!isEndingCall.compareAndSet(false, true)) {
            onComplete?.invoke()
            return
        }
        val session = currentSession
        val duration = callDurationSeconds
        val formattedTime = formatDuration(duration)

        markRoomEnded(session?.roomId)
        markRoomEnded(globalIncomingCall?.callRoomId)
        globalIncomingCall = null

        timeoutJob?.cancel()
        timeoutJob = null
        reinforcementJob?.cancel()
        reinforcementJob = null
        signalingJob?.cancel()
        signalingJob = null
        durationJob?.cancel()
        durationJob = null
        isPollingStatus.set(false)

        stopAllSounds(context)
        dismissCallNotification(context)
        ZegoCallManager.endCall(context, session?.roomId ?: "")
        RealVoipEngine.stopVoipSession(context, session?.roomId)

        if (session != null) {
            CloudflareClient.respondToCall(context, session.roomId, "end", formattedTime)
            CloudflareClient.sendCallSignal(
                context = context,
                callerId = CloudflareClient.getCurrentUserId(context),
                callerName = UserManager.getCurrentUser(context)?.username ?: "user",
                callerAvatar = "",
                receiverId = session.targetUserId,
                roomId = session.roomId,
                isVideo = session.isVideo,
                signalType = "call_ended",
                extraInfo = formattedTime
            )

            // Log call record in history
            val status = if (session.isOutgoing) CallStatus.OUTGOING else CallStatus.INCOMING
            val title = if (session.isVideo) "مكالمة فيديو" else "مكالمة صوتية"
            logCallRecord(
                context,
                session.targetUserName,
                "$title • $formattedTime",
                session.isVideo,
                status
            )
        }

        callState = CallState.ENDED
        endCallNoticeMessage = "انتهت المكالمة • $formattedTime"
        isZegoConnected = false
        zegoConnectNotice = ""

        onComplete?.invoke()

        val endedRoomId = session?.roomId
        scope.launch {
            delay(800)
            resetCallState(endedRoomId)
        }
    }

    /**
     * End call with specific reason (No Answer, Declined, Busy)
     */
    fun endCallWithReason(context: Context, reason: CallState, notice: String) {
        if (!isEndingCall.compareAndSet(false, true)) return
        val session = currentSession
        markRoomEnded(session?.roomId)
        markRoomEnded(globalIncomingCall?.callRoomId)
        globalIncomingCall = null

        timeoutJob?.cancel()
        timeoutJob = null
        reinforcementJob?.cancel()
        reinforcementJob = null
        signalingJob?.cancel()
        signalingJob = null
        durationJob?.cancel()
        durationJob = null
        isPollingStatus.set(false)

        stopAllSounds(context)
        dismissCallNotification(context)
        ZegoCallManager.endCall(context, session?.roomId ?: "")
        RealVoipEngine.stopVoipSession(context, session?.roomId)
        callState = reason
        endCallNoticeMessage = notice
        isZegoConnected = false
        zegoConnectNotice = ""

        if (session != null) {
            CloudflareClient.respondToCall(
                context,
                session.roomId,
                if (reason == CallState.REJECTED || reason == CallState.DECLINED) "decline" else "end"
            )
            logCallRecord(
                context,
                session.targetUserName,
                notice,
                session.isVideo,
                CallStatus.MISSED
            )
        }

        // Play busy / disconnect tone safely
        try {
            val tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 500)
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    tone.stopTone()
                    tone.release()
                } catch (_: Exception) {}
            }, 600)
        } catch (_: Throwable) {}

        val endedRoomId = session?.roomId
        scope.launch {
            delay(1200)
            resetCallState(endedRoomId)
        }
    }

    /**
     * Live duration counter (starts ONLY upon CONNECTED)
     */
    private fun startLiveCallTimer() {
        durationJob?.cancel()
        durationJob = scope.launch {
            while (callState == CallState.CONNECTED) {
                delay(1000)
                callDurationSeconds++
            }
        }
    }

    /**
     * Caller Ringback Tone (نغمة رنين وانتظار المتصل المتقطعة)
     * Uses synthesized 440Hz + 480Hz PCM via AudioTrack for guaranteed audibility
     * across all Android devices (earpiece for voice, speaker for video/speakerphone),
     * with a high-volume ToneGenerator fallback.
     */
    private fun startCallerRingbackTone(context: Context) {
        ringbackJob?.cancel()
        ringbackJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val toneDurationMs = 1200
            val pauseDurationMs = 2600
            val totalToneSamples = (sampleRate * toneDurationMs) / 1000
            val fadeSamples = (sampleRate * 25) / 1000
            val pcm = ShortArray(totalToneSamples)
            for (i in 0 until totalToneSamples) {
                val t = i.toDouble() / sampleRate.toDouble()
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples.toDouble()
                    i > totalToneSamples - fadeSamples -> (totalToneSamples - i).toDouble() / fadeSamples.toDouble()
                    else -> 1.0
                }
                val sample = 0.5 * (sin(2.0 * PI * 440.0 * t) + sin(2.0 * PI * 480.0 * t))
                pcm[i] = (sample * env * 22000.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }

            // Slightly wait so VoIP AudioManager mode stabilizes before first burst
            delay(180)
            var currentSpeakerMode: Boolean? = null
            var localTrack: AudioTrack? = null
            var localTone: ToneGenerator? = null

            fun releaseLocalAudio() {
                synchronized(toneLock) {
                    try {
                        localTrack?.pause()
                        localTrack?.flush()
                        localTrack?.release()
                    } catch (_: Throwable) {}
                    if (ringbackTrack === localTrack) ringbackTrack = null
                    localTrack = null

                    try {
                        localTone?.stopTone()
                        localTone?.release()
                    } catch (_: Throwable) {}
                    if (toneGenerator === localTone) toneGenerator = null
                    localTone = null
                }
            }

            fun ensureRingbackTrack(useSpeaker: Boolean): AudioTrack? {
                if (currentSpeakerMode == useSpeaker && localTrack != null) return localTrack
                releaseLocalAudio()
                currentSpeakerMode = useSpeaker
                return try {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val streamVolume = if (useSpeaker) {
                        am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1
                    } else {
                        am?.getStreamVolume(AudioManager.STREAM_VOICE_CALL) ?: 1
                    }
                    // Route via MEDIA when speaker is on (or voice volume is muted to 0), otherwise VOICE_COMMUNICATION
                    val usage = if (useSpeaker || streamVolume == 0) {
                        AudioAttributes.USAGE_MEDIA
                    } else {
                        AudioAttributes.USAGE_VOICE_COMMUNICATION
                    }
                    val attrs = AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                    val byteLen = pcm.size * 2
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(byteLen.coerceAtLeast(AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    track.write(pcm, 0, pcm.size)
                    track.setVolume(if (useSpeaker) 0.72f else 0.90f)
                    synchronized(toneLock) {
                        ringbackTrack = track
                        localTrack = track
                    }
                    track
                } catch (e: Throwable) {
                    Log.w(TAG, "AudioTrack ringback init failed, falling back to ToneGenerator: ${e.message}")
                    null
                }
            }

            try {
                while (isActive && !isEndingCall.get() && (callState == CallState.OUTGOING || callState == CallState.CONNECTING || callState == CallState.RINGING)) {
                    val useSpeaker = isSpeakerOn
                    val track = ensureRingbackTrack(useSpeaker)
                    if (track != null) {
                        try {
                            track.stop()
                            track.reloadStaticData()
                            track.play()
                        } catch (e: Throwable) {
                            Log.w(TAG, "AudioTrack playback failed: ${e.message}")
                            releaseLocalAudio()
                        }
                    } else {
                        try {
                            val streamType = if (useSpeaker) AudioManager.STREAM_MUSIC else AudioManager.STREAM_VOICE_CALL
                            val fallbackTone = synchronized(toneLock) {
                                localTone ?: ToneGenerator(streamType, 90).also {
                                    toneGenerator = it
                                    localTone = it
                                }
                            }
                            fallbackTone.startTone(ToneGenerator.TONE_SUP_RINGTONE, toneDurationMs)
                        } catch (_: Throwable) {}
                    }
                    delay((toneDurationMs + pauseDurationMs).toLong())
                }
            } catch (e: Throwable) {
                Log.w(TAG, "[ZEGO-ERROR] Ringback tone error: ${e.message}")
            } finally {
                releaseLocalAudio()
            }
        }
    }

    /**
     * Stop all audio and vibration
     */
    fun stopAllSounds(context: Context) {
        ringbackJob?.cancel()
        ringbackJob = null
        synchronized(toneLock) {
            try {
                ringbackTrack?.pause()
                ringbackTrack?.flush()
                ringbackTrack?.stop()
                ringbackTrack?.release()
            } catch (_: Exception) {}
            ringbackTrack = null
            try {
                toneGenerator?.stopTone()
                toneGenerator?.release()
            } catch (_: Exception) {}
            toneGenerator = null
        }

        synchronized(ringLock) {
            activeRingingRoomId = null
            try {
                incomingRingtone?.stop()
            } catch (_: Exception) {}
            incomingRingtone = null

            try {
                incomingMediaPlayer?.let { mp ->
                    if (mp.isPlaying) mp.stop()
                    mp.release()
                }
            } catch (_: Exception) {}
            incomingMediaPlayer = null

            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    (ringAudioFocusRequest as? AudioFocusRequest)?.let { am?.abandonAudioFocusRequest(it) }
                    ringAudioFocusRequest = null
                }
                if (!RealVoipEngine.isSessionActive() && (!CallActivity.isCallActive || CallActivity.isRingingOnly)) {
                    am?.mode = AudioManager.MODE_NORMAL
                }
            } catch (_: Exception) {}
        }

        try {
            val vib = vibrator ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.cancel()
        } catch (_: Exception) {}
    }

    fun ensureRecipientRingtonePlaying(context: Context) {
        val inc = globalIncomingCall ?: return
        val canRing = !CallActivity.isCallActive || CallActivity.isRingingOnly
        if (!canRing || isCallDismissed(inc.callRoomId)) return
        val alreadyPlaying = synchronized(ringLock) {
            activeRingingRoomId == inc.callRoomId &&
                ((incomingRingtone?.isPlaying == true) || (incomingMediaPlayer?.isPlaying == true))
        }
        if (!alreadyPlaying) {
            startRecipientRingtone(context, inc.callRoomId)
        }
    }

    /**
     * Start incoming ringtone on recipient device immediately before call is answered
     */
    fun startRecipientRingtone(context: Context, roomId: String = globalIncomingCall?.callRoomId.orEmpty()) {
        val appCtx = context.applicationContext ?: context
        if (!AppSettingsManager.shouldPlayCallSound(appCtx)) return
        RealVoipEngine.notifyVoipCallSessionChanged(true)
        synchronized(ringLock) {
            val alreadyPlayingSameRoom = roomId.isNotBlank() &&
                activeRingingRoomId == roomId &&
                ((incomingRingtone?.isPlaying == true) || (incomingMediaPlayer?.isPlaying == true))
            if (alreadyPlayingSameRoom) return
            activeRingingRoomId = roomId.ifBlank { null }
            try {
                val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val attrs = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener { }
                            .build()
                        ringAudioFocusRequest = req
                        am.requestAudioFocus(req)
                    }
                    if (!CallActivity.isCallActive || CallActivity.isRingingOnly) {
                        am.mode = AudioManager.MODE_RINGTONE
                    }
                }

                val alertUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

                var startedSound = false
                if (alertUri != null) {
                    try {
                        incomingRingtone?.stop()
                    } catch (_: Exception) {}
                    val ringtone = RingtoneManager.getRingtone(appCtx, alertUri)
                    if (ringtone != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            ringtone.isLooping = true
                        }
                        ringtone.audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        ringtone.play()
                        incomingRingtone = ringtone
                        startedSound = ringtone.isPlaying
                    }

                    // Fallback looping MediaPlayer if Ringtone failed to start or is unavailable
                    if (!startedSound) {
                        try {
                            incomingMediaPlayer?.release()
                        } catch (_: Exception) {}
                        incomingMediaPlayer = MediaPlayer().apply {
                            setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build()
                            )
                            setDataSource(appCtx, alertUri)
                            isLooping = true
                            prepare()
                            start()
                        }
                    }
                }

                vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val vibAttrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0, 900, 1000, 900, 1000), 0),
                        vibAttrs
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(longArrayOf(0, 900, 1000, 900, 1000), 0)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Recipient ringtone error: ${e.message}")
            }
        }
    }

    /**
     * Real-time signal poller
     */
    private fun startSignalingPoller(
        context: Context,
        roomId: String,
        targetUserId: String,
        isOutgoing: Boolean
    ) {
        signalingJob?.cancel()
        isPollingStatus.set(false)
        signalingJob = scope.launch(Dispatchers.IO) {
            while (isActive && currentSession != null && !isEndingCall.get()) {
                if (isPollingStatus.compareAndSet(false, true)) {
                    CloudflareClient.getCallStatus(context, roomId) { status ->
                        isPollingStatus.set(false)
                        if (isEndingCall.get()) return@getCallStatus
                        when (status) {
                            "ringing" -> {
                                if (callState == CallState.CONNECTING || callState == CallState.OUTGOING) {
                                    callState = CallState.RINGING
                                }
                            }
                            "calling", "waiting", "unknown" -> {
                                // Call is pending / waiting for recipient response
                            }
                            "connected", "accept" -> {
                                if (callState != CallState.CONNECTED) {
                                    timeoutJob?.cancel()
                                    reinforcementJob?.cancel()
                                    stopAllSounds(context)
                                    callState = CallState.CONNECTED
                                    startLiveCallTimer()
                                    RealVoipEngine.ensureAudioCaptureStarted(context)
                                    ZegoCallManager.setSpeakerEnabled(context, isSpeakerOn)
                                }
                            }
                            "declined" -> {
                                if (callState != CallState.ENDED && callState != CallState.DECLINED) {
                                    endCallWithReason(context, CallState.DECLINED, "تم رفض المكالمة")
                                }
                            }
                            "ended" -> {
                                if (callState != CallState.ENDED && callState != CallState.DECLINED) {
                                    endCallWithReason(context, CallState.ENDED, "انتهت المكالمة")
                                }
                            }
                        }
                    }
                }
                delay(500)
            }
        }
    }

    fun createCallNotificationChannel(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val name = "المكالمات الواردة"
            val descriptionText = "إشعارات ونغمات المكالمات الصوتية والفيديو"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance).apply {
                description = descriptionText
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                enableVibration(false)
                setSound(null, null)
            }
            notificationManager?.createNotificationChannel(channel)

            if (notificationManager?.getNotificationChannel(NOTIFICATION_SILENT_CHANNEL_ID) == null) {
                val silentChannel = NotificationChannel(
                    NOTIFICATION_SILENT_CHANNEL_ID,
                    "مكالمات صامتة",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "إشعارات المكالمات في الوضع الصامت"
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    enableVibration(false)
                    setSound(null, null)
                }
                notificationManager?.createNotificationChannel(silentChannel)
            }
        }
    }

    private fun showIncomingCallNotification(context: Context, callData: IncomingCallData) {
        try {
            val appCtx = context.applicationContext ?: context
            if (!AppSettingsManager.isNotificationsEnabled(appCtx)) return
            createCallNotificationChannel(appCtx)
            val playSound = AppSettingsManager.shouldPlayCallSound(appCtx)
            val targetChannel = if (playSound) NOTIFICATION_CHANNEL_ID else NOTIFICATION_SILENT_CHANNEL_ID

            val baseReqCode = callData.callRoomId.hashCode()
            val ringScreenIntent = Intent(appCtx, CallActivity::class.java).apply {
                action = "com.almahala.netplay.INCOMING_${callData.callRoomId}"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra("callID", callData.callRoomId)
                putExtra("isVideo", callData.isVideo)
                putExtra("isIncoming", true)
                putExtra("showIncomingUi", true)
                putExtra("autoAccept", false)
                putExtra("targetUserId", callData.callerId)
                putExtra("targetUserName", callData.callerName)
                putExtra("targetUserAvatar", callData.callerAvatar)
            }
            val fullScreenPendingIntent = PendingIntent.getActivity(
                appCtx,
                baseReqCode,
                ringScreenIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val answerIntent = Intent(appCtx, CallActivity::class.java).apply {
                action = "com.almahala.netplay.ANSWER_${callData.callRoomId}"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra("callID", callData.callRoomId)
                putExtra("isVideo", callData.isVideo)
                putExtra("isIncoming", true)
                putExtra("showIncomingUi", false)
                putExtra("autoAccept", true)
                putExtra("targetUserId", callData.callerId)
                putExtra("targetUserName", callData.callerName)
                putExtra("targetUserAvatar", callData.callerAvatar)
            }
            val answerPendingIntent = PendingIntent.getActivity(
                appCtx,
                baseReqCode + 1,
                answerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val declineIntent = Intent(appCtx, CallActionReceiver::class.java).apply {
                action = CallActionReceiver.ACTION_DECLINE_CALL
                putExtra("roomId", callData.callRoomId)
                putExtra("callerId", callData.callerId)
                putExtra("isVideo", callData.isVideo)
            }
            val declinePendingIntent = PendingIntent.getBroadcast(
                appCtx,
                baseReqCode + 2,
                declineIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val callTypeStr = if (callData.isVideo) "مكالمة فيديو واردة" else "مكالمة صوتية واردة"
            val builder = NotificationCompat.Builder(appCtx, targetChannel)
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setContentTitle(callTypeStr)
                .setContentText(callData.callerName)
                .setPriority(if (playSound) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(false)
                .setOngoing(true)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setContentIntent(fullScreenPendingIntent)
                .addAction(android.R.drawable.ic_menu_call, "رد", answerPendingIntent)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "رفض", declinePendingIntent)

            if (!playSound) {
                builder.setSilent(true)
            }

            val notificationManager = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.notify(CALL_NOTIFICATION_ID, builder.build())
        } catch (e: Exception) {
            Log.w(TAG, "showIncomingCallNotification warning: ${e.message}")
        }
    }

    fun dismissCallNotification(context: Context) {
        try {
            val appCtx = context.applicationContext ?: context
            val notificationManager = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.cancel(CALL_NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    /**
     * Log call record to SQLite/Prefs
     */
    private fun logCallRecord(
        context: Context,
        name: String,
        timeOrDuration: String,
        isVideo: Boolean,
        status: CallStatus
    ) {
        try {
            val timeFormatted = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            val resolvedAvatar = CloudflareClient.normalizeAvatarUrl(context, currentSession?.targetUserAvatar)
                .ifBlank { CloudflareClient.getCachedUserAvatar(context, currentSession?.targetUserId, name) }
            CallHistoryManager.addRecord(
                context,
                RealCallRecord(
                    id = "call_rec_${System.currentTimeMillis()}",
                    name = name,
                    avatar = resolvedAvatar,
                    time = "$timeFormatted • $timeOrDuration",
                    isVideo = isVideo,
                    status = status
                )
            )
        } catch (_: Exception) {}
    }

    fun resetCallState(onlyIfRoomId: String? = null) {
        if (onlyIfRoomId != null && currentSession != null && currentSession?.roomId != onlyIfRoomId) {
            return
        }
        timeoutJob?.cancel()
        timeoutJob = null
        reinforcementJob?.cancel()
        reinforcementJob = null
        signalingJob?.cancel()
        signalingJob = null
        durationJob?.cancel()
        durationJob = null
        ringbackJob?.cancel()
        ringbackJob = null
        isPollingStatus.set(false)
        isEndingCall.set(false)
        currentSession = null
        callState = CallState.IDLE
        callDurationSeconds = 0
        endCallNoticeMessage = ""
        isZegoConnected = false
        zegoConnectNotice = ""
        handledCallActions.clear()
        launchedIncomingActivityRooms.clear()
    }

    fun formatDuration(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }
}
