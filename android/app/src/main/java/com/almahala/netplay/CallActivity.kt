package com.almahala.netplay

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CallState
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import com.almahala.netplay.ui.compose.IncomingCallAlertModal
import com.almahala.netplay.ui.compose.IncomingCallData
import com.almahala.netplay.ui.compose.ModernCallScreen
import com.almahala.netplay.ui.compose.NetPlayTheme

class CallActivity : AppCompatActivity() {

    companion object {
        var isCallActive: Boolean = false
        var isRingingOnly: Boolean = false
        var currentActiveRoomId: String = ""
        @Volatile var activeActivityToken: Long = 0L

        fun stopAllRingtones(context: Context) {
            CallSignalingManager.stopAllSounds(context)
        }
    }

    private val instanceToken = System.nanoTime()
    private val PERMISSION_REQUEST_CODE = 1001

    private var callID: String = ""
    private var isVideo: Boolean = false
    private var isIncoming: Boolean = false
    private var targetUserId: String = ""
    private var targetUserName: String = ""
    private var targetUserAvatar: String = ""
    private var powerManager: PowerManager? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var isEnding: Boolean = false
    private var isMinimizing: Boolean = false
    private var isActivityResumed: Boolean = false
    private var isShowingIncomingUi by mutableStateOf(false)
    private var pendingCameraAfterPermission: Boolean = false

    @SuppressLint("WakelockTimeout")
    private fun updateProximityWakeLock() {
        val shouldTurnOffNearEar = isActivityResumed &&
            isCallActive &&
            !isRingingOnly &&
            !isShowingIncomingUi &&
            !isEnding &&
            !isMinimizing &&
            !isFinishing &&
            !isDestroyed &&
            !CallSignalingManager.isSpeakerOn &&
            !CallSignalingManager.isCameraOn

        try {
            if (shouldTurnOffNearEar) {
                val pm = powerManager ?: (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.also {
                    powerManager = it
                } ?: return
                if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                    if (proximityWakeLock == null) {
                        proximityWakeLock = pm.newWakeLock(
                            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                            "almahala:call_proximity"
                        ).apply {
                            setReferenceCounted(false)
                        }
                    }
                    val wl = proximityWakeLock
                    if (wl != null && !wl.isHeld) {
                        wl.acquire(60 * 60 * 1000L)
                    }
                }
            } else {
                releaseProximityWakeLock(waitForNoProximity = true)
            }
        } catch (e: Throwable) {
            Log.w("CallActivity", "Proximity WakeLock update warning: ${e.message}")
        }
    }

    private fun releaseProximityWakeLock(waitForNoProximity: Boolean) {
        try {
            val wl = proximityWakeLock ?: return
            if (wl.isHeld) {
                if (waitForNoProximity) {
                    wl.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
                } else {
                    wl.release()
                }
            }
        } catch (_: Throwable) {}
    }

    private fun minimizeCallSafely() {
        if (isEnding) return
        isMinimizing = true
        releaseProximityWakeLock(waitForNoProximity = false)
        if (!isFinishing && !isDestroyed) {
            finish()
        }
    }

    private fun terminateCallSafely() {
        if (isEnding) return
        isEnding = true
        isMinimizing = false
        val wasRingingOnly = isRingingOnly || isShowingIncomingUi
        isRingingOnly = false
        isShowingIncomingUi = false
        isCallActive = false
        AppSettingsManager.setPeerCallProtection(this, false)
        releaseProximityWakeLock(waitForNoProximity = false)
        try {
            if (wasRingingOnly && isIncoming) {
                CallSignalingManager.declineIncomingCall(
                    context = this,
                    callerId = targetUserId,
                    roomId = callID,
                    isVideo = isVideo
                )
            } else {
                CallSignalingManager.endCall(this)
            }
        } catch (_: Throwable) {}
        if (!isFinishing && !isDestroyed) {
            finish()
        }
    }

    private fun startAcceptedIncomingSession() {
        isRingingOnly = false
        isShowingIncomingUi = false
        stopAllRingtones(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                km?.requestDismissKeyguard(this, null)
            }
        } catch (_: Throwable) {}
        CallSignalingManager.acceptIncomingCall(
            context = this,
            callerId = targetUserId,
            callerName = targetUserName,
            callerAvatar = targetUserAvatar,
            roomId = callID,
            isVideo = isVideo
        )
        checkAndRequestPermissions()
        updateProximityWakeLock()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                minimizeCallSafely()
            }
        })
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        // 1. Edge-to-edge status bar: header gradient seamlessly connects behind battery, wifi, and network icons
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        isEnding = false
        isMinimizing = false

        activeActivityToken = instanceToken
        callID = intent.getStringExtra("callID") ?: "call_${System.currentTimeMillis()}"
        isVideo = intent.getBooleanExtra("isVideo", false)
        isIncoming = intent.getBooleanExtra("isIncoming", false)
        val showIncomingUi = intent.getBooleanExtra("showIncomingUi", false)
        val autoAccept = intent.getBooleanExtra("autoAccept", false)
        targetUserId = intent.getStringExtra("targetUserId") ?: intent.getStringExtra("targetUserName") ?: "user"
        targetUserName = intent.getStringExtra("targetUserName") ?: "مستخدم"
        targetUserAvatar = intent.getStringExtra("targetUserAvatar") ?: ""

        setVolumeControlStream(AudioManager.STREAM_VOICE_CALL)
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager

        val existingSession = CallSignalingManager.currentSession
        val hasDifferentLiveCall = existingSession != null &&
            existingSession.roomId != callID &&
            CallSignalingManager.callState !in listOf(
                CallState.IDLE,
                CallState.ENDED,
                CallState.REJECTED,
                CallState.DECLINED,
                CallState.TIMEOUT,
                CallState.FAILED
            )
        if (hasDifferentLiveCall && existingSession != null) {
            callID = existingSession.roomId
            isVideo = existingSession.isVideo
            isIncoming = !existingSession.isOutgoing
            targetUserId = existingSession.targetUserId
            targetUserName = existingSession.targetUserName
            targetUserAvatar = existingSession.targetUserAvatar
        }

        val currentSessionAfterAlign = CallSignalingManager.currentSession
        val isResumingExisting = currentSessionAfterAlign != null &&
            currentSessionAfterAlign.roomId == callID &&
            CallSignalingManager.callState != CallState.ENDED &&
            CallSignalingManager.callState != CallState.IDLE &&
            CallSignalingManager.callState != CallState.DECLINED &&
            CallSignalingManager.callState != CallState.TIMEOUT &&
            CallSignalingManager.callState != CallState.FAILED

        if (!isResumingExisting && CallSignalingManager.isCallDismissed(callID)) {
            isEnding = true
            isCallActive = false
            isRingingOnly = false
            finish()
            return
        }

        if (!isResumingExisting && !isIncoming && com.almahala.netplay.network.CloudflareClient.isSelfUserIdentifier(this, targetUserId, targetUserName)) {
            android.widget.Toast.makeText(this, "لا يمكنك الاتصال بنفسك", android.widget.Toast.LENGTH_SHORT).show()
            isEnding = true
            isCallActive = false
            isRingingOnly = false
            finish()
            return
        }

        currentActiveRoomId = callID
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isVideo
            isAppearanceLightNavigationBars = !isVideo
        }

        if (!isResumingExisting && isIncoming && showIncomingUi && !autoAccept) {
            isRingingOnly = true
            isShowingIncomingUi = true
            isCallActive = true
            CallSignalingManager.ensureRecipientRingtonePlaying(this)
        } else {
            isRingingOnly = false
            isShowingIncomingUi = false
            isCallActive = true
            stopAllRingtones(this)

            // Start Call Signaling Session only if not already live (e.g. returning from minimized top banner)
            if (!isResumingExisting) {
                if (isIncoming) {
                    startAcceptedIncomingSession()
                } else {
                    CallSignalingManager.startOutgoingCall(
                        context = this,
                        targetUserId = targetUserId,
                        targetUserName = targetUserName,
                        targetUserAvatar = targetUserAvatar,
                        isVideo = isVideo,
                        roomId = callID
                    )
                }
            }
        }

        // Set modern Compose Call Screen matching app's theme and Arabic design
        setContent {
            NetPlayTheme {
                if (isShowingIncomingUi) {
                    val activeIncoming = CallSignalingManager.globalIncomingCall
                    LaunchedEffect(activeIncoming) {
                        if (activeIncoming == null && isShowingIncomingUi && !isEnding) {
                            if (CallSignalingManager.isCallDismissed(callID)) {
                                isEnding = true
                                isRingingOnly = false
                                isShowingIncomingUi = false
                                isCallActive = false
                                finish()
                            }
                        }
                    }
                    val incData = activeIncoming ?: IncomingCallData(
                        callerId = targetUserId,
                        callerName = targetUserName,
                        callerAvatar = targetUserAvatar,
                        callRoomId = callID,
                        isVideo = isVideo,
                        timestamp = System.currentTimeMillis()
                    )
                    IncomingCallAlertModal(
                        callData = incData,
                        onAccept = {
                            startAcceptedIncomingSession()
                        },
                        onDecline = {
                            terminateCallSafely()
                        }
                    )
                } else {
                    val resolvedAvatarForCall = CallSignalingManager.currentSession?.targetUserAvatar
                        ?.ifBlank { targetUserAvatar } ?: targetUserAvatar
                    ModernCallScreen(
                        callerName = targetUserName,
                        callerAvatar = resolvedAvatarForCall,
                        isVideoCall = isVideo,
                        targetUserId = targetUserId,
                        onEndCall = {
                            terminateCallSafely()
                        },
                    onMinimize = {
                        minimizeCallSafely()
                    },
                    onToggleMute = { muted ->
                        try {
                            RealVoipEngine.setMute(muted)
                        } catch (_: Exception) {}
                    },
                    onToggleSpeaker = { speaker ->
                        try {
                            RealVoipEngine.setSpeaker(this@CallActivity, speaker)
                        } catch (_: Exception) {}
                        updateProximityWakeLock()
                    },
                    onToggleCamera = { camera ->
                        try {
                            if (camera && ContextCompat.checkSelfPermission(this@CallActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                                pendingCameraAfterPermission = true
                                CallSignalingManager.isCameraOn = false
                                ActivityCompat.requestPermissions(this@CallActivity, arrayOf(Manifest.permission.CAMERA), PERMISSION_REQUEST_CODE)
                            } else {
                                pendingCameraAfterPermission = false
                                CallSignalingManager.isCameraOn = camera
                                ZegoCallManager.setCameraEnabled(camera)
                            }
                        } catch (_: Exception) {}
                        updateProximityWakeLock()
                    },
                    onSwitchCamera = {
                        try {
                            ZegoCallManager.switchCamera()
                        } catch (_: Exception) {}
                    }
                    )
                }
            }
        }

        if (!isShowingIncomingUi) {
            checkAndRequestPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        AppSettingsManager.markActivityResumed(this)
        updateProximityWakeLock()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))
        }
    }

    override fun onPause() {
        super.onPause()
        isActivityResumed = false
        releaseProximityWakeLock(waitForNoProximity = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newRoomId = intent.getStringExtra("callID") ?: ""
        if (newRoomId.isNotBlank() && CallSignalingManager.isCallDismissed(newRoomId)) {
            if (!isFinishing && !isDestroyed) finish()
            return
        }
        isMinimizing = false
        val newAutoAccept = intent.getBooleanExtra("autoAccept", false)
        if (newRoomId.isNotBlank()) {
            callID = newRoomId
            currentActiveRoomId = newRoomId
        }
        targetUserId = intent.getStringExtra("targetUserId") ?: targetUserId
        targetUserName = intent.getStringExtra("targetUserName") ?: targetUserName
        targetUserAvatar = intent.getStringExtra("targetUserAvatar") ?: targetUserAvatar
        isVideo = intent.getBooleanExtra("isVideo", isVideo)
        isIncoming = intent.getBooleanExtra("isIncoming", isIncoming)
        if (newAutoAccept && isShowingIncomingUi) {
            startAcceptedIncomingSession()
        } else {
            updateProximityWakeLock()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        minimizeCallSafely()
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseProximityWakeLock(waitForNoProximity = false)
        proximityWakeLock = null

        // If another newer CallActivity instance superseded us, do NOT tear down the live call
        if (activeActivityToken != instanceToken) {
            return
        }

        val wasRingingOnly = isRingingOnly || isShowingIncomingUi
        val keepActiveMinimized = isMinimizing &&
            !isEnding &&
            CallSignalingManager.currentSession != null &&
            CallSignalingManager.callState != CallState.ENDED &&
            CallSignalingManager.callState != CallState.IDLE
        val keepRingingMinimized = isMinimizing &&
            !isEnding &&
            wasRingingOnly &&
            isIncoming &&
            CallSignalingManager.globalIncomingCall != null

        if (keepActiveMinimized || keepRingingMinimized) {
            return
        }

        isRingingOnly = false
        isShowingIncomingUi = false
        isCallActive = false
        currentActiveRoomId = ""
        AppSettingsManager.setPeerCallProtection(this, false)
        if (!isEnding) {
            isEnding = true
            try {
                if (wasRingingOnly && isIncoming) {
                    CallSignalingManager.declineIncomingCall(this, targetUserId, callID, isVideo)
                } else {
                    CallSignalingManager.endCall(this)
                }
            } catch (_: Throwable) {}
            CallSignalingManager.stopAllSounds(this)
            ZegoCallManager.endCall(this, callID)
            RealVoipEngine.stopVoipSession(this, callID)
        } else {
            CallSignalingManager.stopAllSounds(this)
            RealVoipEngine.stopVoipSession(this, callID)
        }
    }

    private fun checkAndRequestPermissions() {
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        Log.d("CallActivity", "[ANDROID-PERM] CallActivity check: RECORD_AUDIO=$hasMic CAMERA=$hasCam BLUETOOTH_CONNECT=$hasBt isVideo=$isVideo")

        val permissions = mutableListOf<String>()
        if (!hasMic) permissions.add(Manifest.permission.RECORD_AUDIO)
        if (isVideo && !hasCam) permissions.add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBt) permissions.add(Manifest.permission.BLUETOOTH_CONNECT)

        if (permissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, permissions.toTypedArray(), PERMISSION_REQUEST_CODE)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            val audioIdx = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
            val hasMicNow = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasCamNow = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            Log.d("CallActivity", "[ANDROID-PERM] onRequestPermissionsResult: RECORD_AUDIO=$hasMicNow CAMERA=$hasCamNow")
            if (audioIdx != -1 && grantResults.getOrNull(audioIdx) == PackageManager.PERMISSION_GRANTED) {
                RealVoipEngine.ensureAudioCaptureStarted(this)
                val myUserId = com.almahala.netplay.network.CloudflareClient.getCurrentUserId(this)
                ZegoCallManager.ensureAudioPublishingAfterPermission(
                    context = this,
                    roomId = callID,
                    userId = myUserId,
                    muted = CallSignalingManager.isMuted
                )
            } else if (audioIdx != -1) {
                Log.e("CallActivity", "[ANDROID-PERM] RECORD_AUDIO denied by user in CallActivity!")
            }
            val camIdx = permissions.indexOf(Manifest.permission.CAMERA)
            if (camIdx != -1 && grantResults.getOrNull(camIdx) == PackageManager.PERMISSION_GRANTED) {
                if (isVideo || pendingCameraAfterPermission || CallSignalingManager.isCameraOn) {
                    pendingCameraAfterPermission = false
                    CallSignalingManager.isCameraOn = true
                    ZegoCallManager.setCameraEnabled(true)
                    updateProximityWakeLock()
                }
            } else if (camIdx != -1) {
                pendingCameraAfterPermission = false
                if (!hasCamNow) {
                    Log.e("CallActivity", "[ANDROID-PERM] CAMERA denied by user in CallActivity!")
                }
            }
        }
    }
}
