package com.almahala.netplay.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * RealVoipEngine: Unified AudioManager, AudioFocus & hardware device routing coordinator
 * for 1-to-1 VoIP Calls and Watch-Party Intercom rooms without AudioFocus conflicts.
 */
object RealVoipEngine {
    private const val TAG = "RealVoipEngine"

    private val isMuted = AtomicBoolean(false)
    private val isSpeaker = AtomicBoolean(true)
    private val hasActiveSession = AtomicBoolean(false)
    @Volatile private var currentRoomId: String = ""
    private var audioFocusRequest: Any? = null
    private val speakerRequestSeq = AtomicInteger(0)
    private val audioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RealVoipAudioRoute").apply { isDaemon = true }
    }
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Log.d(TAG, "[AUDIO-FOCUS] Transient loss during VoIP")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.d(TAG, "[AUDIO-FOCUS] Regained VoIP audio focus")
            }
        }
    }

    /** Optional legacy hook invoked on background/caller thread when a 1-to-1 VoIP session starts or stops. */
    @Volatile var onVoipCallSessionStateChanged: ((active: Boolean) -> Unit)? = null
    private val voipSessionListeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addVoipCallSessionListener(listener: (Boolean) -> Unit) {
        if (!voipSessionListeners.contains(listener)) {
            voipSessionListeners.add(listener)
        }
    }

    fun removeVoipCallSessionListener(listener: (Boolean) -> Unit) {
        voipSessionListeners.remove(listener)
    }

    fun notifyVoipCallSessionChanged(active: Boolean) {
        try {
            onVoipCallSessionStateChanged?.invoke(active)
        } catch (_: Throwable) {}
        voipSessionListeners.forEach { listener ->
            try { listener(active) } catch (_: Throwable) {}
        }
    }

    fun isSessionActive(): Boolean = hasActiveSession.get()

    private fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun ensureStreamVolumeAudible(audioManager: AudioManager?, streamType: Int, minFraction: Float = 0.70f) {
        if (audioManager == null) return
        try {
            val maxVol = audioManager.getStreamMaxVolume(streamType)
            val curVol = audioManager.getStreamVolume(streamType)
            if (maxVol > 0) {
                val targetMin = (maxVol * minFraction).toInt().coerceAtLeast(1)
                if (curVol <= 0 || curVol < (maxVol * 0.40f).toInt()) {
                    audioManager.setStreamVolume(streamType, targetMin, 0)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "ensureStreamVolumeAudible warning: ${e.message}")
        }
    }

    private fun requestVoiceAudioFocus(audioManager: AudioManager?) {
        if (audioManager == null) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest == null) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(true)
                        .setOnAudioFocusChangeListener(focusChangeListener)
                        .build()
                    (audioFocusRequest as? AudioFocusRequest)?.let { audioManager.requestAudioFocus(it) }
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "AudioFocus request warning: ${e.message}")
        }
    }

    private fun abandonVoiceAudioFocus(audioManager: AudioManager?) {
        if (audioManager == null) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusChangeListener)
            }
        } catch (_: Exception) {}
    }

    /**
     * Route 1-to-1 communication audio across Speaker / Earpiece / Wired Headset / Bluetooth.
     * Executed strictly off the main UI thread to prevent AudioService binder stalls / ANRs.
     */
    fun applyCommunicationRoute(context: Context, speakerOn: Boolean) {
        val appCtx = context.applicationContext ?: context
        val seq = speakerRequestSeq.incrementAndGet()
        audioExecutor.execute {
            if (seq != speakerRequestSeq.get()) return@execute
            applyCommunicationRouteInternal(appCtx, speakerOn)
        }
    }

    fun syncRouteOnlyAsync(context: Context, speakerOn: Boolean) {
        isSpeaker.set(speakerOn)
        if (!hasActiveSession.get()) return
        val appCtx = context.applicationContext ?: context
        val seq = speakerRequestSeq.incrementAndGet()
        audioExecutor.execute {
            if (seq != speakerRequestSeq.get()) return@execute
            applyCommunicationRouteInternal(appCtx, speakerOn)
        }
    }

    private fun applyCommunicationRouteInternal(context: Context, speakerOn: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (hasActiveSession.get() && am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            var handledModernRoute = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                val btOrWired = if (hasBluetoothConnectPermission(context)) {
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_HEARING_AID ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                } else {
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                }
                val chosen = when {
                    speakerOn -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: btOrWired
                    btOrWired != null -> btOrWired
                    else -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (chosen != null) {
                    val currentDev = try { am.communicationDevice } catch (_: Throwable) { null }
                    if (currentDev == null || currentDev.id != chosen.id) {
                        val ok = am.setCommunicationDevice(chosen)
                        Log.d(TAG, "[AUDIO-ROUTE] setCommunicationDevice(${chosen.type}:${chosen.productName}) -> ok=$ok")
                    }
                    handledModernRoute = true
                }
            }
            if (!handledModernRoute) {
                @Suppress("DEPRECATION")
                if (am.isSpeakerphoneOn != speakerOn) {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = speakerOn
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "applyCommunicationRoute warning: ${e.message}")
        }
    }

    private fun logAudioState(context: Context, stage: String) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val hasMicPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val voiceVol = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            val voiceMax = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            val musicVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val musicMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val commDev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.communicationDevice?.let { "${it.type}:${it.productName}" } ?: "none"
            } else {
                "legacy"
            }
            @Suppress("DEPRECATION")
            val spk = am.isSpeakerphoneOn
            Log.d(
                TAG,
                "[AUDIO-DIAG] $stage: micPerm=$hasMicPerm mode=${am.mode} micMute=${am.isMicrophoneMute} speaker=$spk commDev=$commDev voiceVol=$voiceVol/$voiceMax musicVol=$musicVol/$musicMax"
            )
        } catch (_: Throwable) {}
    }

    /**
     * Prepare 1-to-1 VoIP call audio session cleanly: pauses active Watch-Party media,
     * acquires VOICE_COMMUNICATION focus, sets MODE_IN_COMMUNICATION & hardware route.
     */
    fun startVoipSession(
        context: Context,
        roomId: String,
        isOutgoing: Boolean,
        speakerOn: Boolean = true
    ) {
        val appCtx = context.applicationContext ?: context
        if (hasActiveSession.get() && currentRoomId == roomId && roomId.isNotEmpty()) {
            applyCommunicationRoute(appCtx, isSpeaker.get())
            return
        }
        currentRoomId = roomId
        hasActiveSession.set(true)
        isSpeaker.set(speakerOn)
        isMuted.set(false)

        notifyVoipCallSessionChanged(true)

        val seq = speakerRequestSeq.incrementAndGet()
        audioExecutor.execute {
            val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            requestVoiceAudioFocus(audioManager)
            try {
                if (audioManager != null && audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                if (audioManager?.isMicrophoneMute == true) {
                    audioManager.isMicrophoneMute = false
                }
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.85f)
                if (seq == speakerRequestSeq.get()) {
                    applyCommunicationRouteInternal(appCtx, speakerOn)
                }
                logAudioState(appCtx, "startVoipSession(outgoing=$isOutgoing,speaker=$speakerOn)")
            } catch (e: Throwable) {
                Log.w(TAG, "startVoipSession warning: ${e.message}")
            }
        }
    }

    /**
     * Prepare Watch-Party audio environment without breaking USAGE_MEDIA video playback.
     */
    fun ensureWatchPartyAudioReady(context: Context, speakerOn: Boolean = true) {
        val appCtx = context.applicationContext ?: context
        hasActiveSession.set(false)
        currentRoomId = ""
        isSpeaker.set(speakerOn)
        audioExecutor.execute {
            try {
                val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager != null) {
                    if (audioManager.mode != AudioManager.MODE_NORMAL) {
                        audioManager.mode = AudioManager.MODE_NORMAL
                    }
                    if (audioManager.isMicrophoneMute) {
                        audioManager.isMicrophoneMute = false
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        try {
                            if (audioManager.communicationDevice != null) {
                                audioManager.clearCommunicationDevice()
                            }
                        } catch (_: Throwable) {}
                    }
                    ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
                }
                logAudioState(appCtx, "ensureWatchPartyAudioReady(speaker=$speakerOn)")
            } catch (e: Throwable) {
                Log.w(TAG, "ensureWatchPartyAudioReady warning: ${e.message}")
            }
        }
    }

    /**
     * Unmute hardware mic and confirm audible communication volumes & route.
     */
    fun ensureAudioCaptureStarted(context: Context) {
        val appCtx = context.applicationContext ?: context
        audioExecutor.execute {
            val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            try {
                if (hasActiveSession.get() && audioManager != null && audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                if (audioManager?.isMicrophoneMute == true) {
                    audioManager.isMicrophoneMute = false
                }
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.85f)
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
                if (hasActiveSession.get()) {
                    applyCommunicationRouteInternal(appCtx, isSpeaker.get())
                }
                logAudioState(appCtx, "ensureAudioCaptureStarted")
            } catch (_: Throwable) {}
        }
    }

    /**
     * Mute / Unmute local microphone via ZegoCallManager.
     */
    fun setMute(muted: Boolean) {
        isMuted.set(muted)
        ZegoCallManager.setMicrophoneMute(muted)
    }

    /**
     * Switch Speaker / Earpiece / Bluetooth cleanly via both AudioManager and Agora RTC Engine.
     */
    fun setSpeaker(context: Context, speaker: Boolean) {
        val appCtx = context.applicationContext ?: context
        isSpeaker.set(speaker)
        val seq = speakerRequestSeq.incrementAndGet()
        audioExecutor.execute {
            try {
                val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (audioManager?.isMicrophoneMute == true) {
                    audioManager.isMicrophoneMute = false
                }
                if (seq == speakerRequestSeq.get() && hasActiveSession.get()) {
                    applyCommunicationRouteInternal(appCtx, speaker)
                }
                logAudioState(appCtx, "setSpeaker($speaker)")
            } catch (e: Throwable) {
                Log.w(TAG, "setSpeaker warning: ${e.message}")
            }
        }
        ZegoCallManager.setSpeakerEnabled(appCtx, speaker)
    }

    /**
     * Release VoIP focus and hardware mode cleanly when leaving a call,
     * without clobbering a separate active Watch-Party room.
     */
    fun stopVoipSession(context: Context, onlyIfRoomId: String? = null) {
        if (!onlyIfRoomId.isNullOrBlank() && currentRoomId.isNotBlank() && currentRoomId != onlyIfRoomId) {
            Log.d(TAG, "stopVoipSession skipped for non-active room=$onlyIfRoomId (active=$currentRoomId)")
            return
        }
        val appCtx = context.applicationContext ?: context
        val wasActive = hasActiveSession.getAndSet(false)
        isMuted.set(false)
        isSpeaker.set(false)
        currentRoomId = ""
        speakerRequestSeq.incrementAndGet()

        audioExecutor.execute {
            try {
                val audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                abandonVoiceAudioFocus(audioManager)
                if (!ZegoCallManager.isRoomActive()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        try { audioManager?.clearCommunicationDevice() } catch (_: Throwable) {}
                    }
                    audioManager?.mode = AudioManager.MODE_NORMAL
                    @Suppress("DEPRECATION")
                    audioManager?.isSpeakerphoneOn = false
                }
                audioManager?.isMicrophoneMute = false
                if (wasActive) {
                    notifyVoipCallSessionChanged(false)
                }
                logAudioState(appCtx, "stopVoipSession")
            } catch (_: Throwable) {}
        }
    }
}
