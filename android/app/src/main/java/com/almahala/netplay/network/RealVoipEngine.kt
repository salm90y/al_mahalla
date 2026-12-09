package com.almahala.netplay.network

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * RealVoipEngine: Audio device coordinator for voice and video calling.
 * Cooperates cleanly with Zego Express Calling Engine without resetting AudioManager mid-stream.
 */
object RealVoipEngine {
    private const val TAG = "RealVoipEngine"

    private val isMuted = AtomicBoolean(false)
    private val isSpeaker = AtomicBoolean(false)
    private val hasActiveSession = AtomicBoolean(false)
    @Volatile private var currentRoomId: String = ""
    private var audioFocusRequest: Any? = null
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { _ -> }

    fun isSessionActive(): Boolean = hasActiveSession.get()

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

    private fun logAudioState(context: Context, stage: String) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val hasMicPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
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
                "[ANDROID-PERM] AudioState($stage): micPerm=$hasMicPerm mode=${am.mode} micMute=${am.isMicrophoneMute} speaker=$spk commDev=$commDev voiceVol=$voiceVol/$voiceMax musicVol=$musicVol/$musicMax"
            )
        } catch (_: Throwable) {}
    }

    private fun applyCommunicationRouting(audioManager: AudioManager?, speaker: Boolean) {
        if (audioManager == null) return
        try {
            audioManager.isMicrophoneMute = false
            ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.80f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val devices = audioManager.availableCommunicationDevices
                    val hasExternal = devices.any {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    if (!hasExternal || speaker) {
                        val targetType = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                        val targetDev = devices.firstOrNull { it.type == targetType }
                        if (targetDev != null) {
                            audioManager.setCommunicationDevice(targetDev)
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "[ANDROID-PERM] setCommunicationDevice warning: ${e.message}")
                }
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speaker
        } catch (e: Throwable) {
            Log.w(TAG, "Communication routing warning: ${e.message}")
        }
    }

    /**
     * Start voice session once per roomId: prepares audible call volumes without fighting Zego's audio routing.
     */
    fun startVoipSession(
        context: Context,
        roomId: String,
        isOutgoing: Boolean,
        speakerOn: Boolean = true
    ) {
        if (hasActiveSession.get() && currentRoomId == roomId && roomId.isNotEmpty()) {
            logAudioState(context, "startVoipSession_reuse")
            return
        }
        currentRoomId = roomId
        hasActiveSession.set(true)
        isSpeaker.set(speakerOn)
        isMuted.set(false)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        requestVoiceAudioFocus(audioManager)
        try {
            if (audioManager != null && audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            applyCommunicationRouting(audioManager, speakerOn)
            logAudioState(context, "startVoipSession(outgoing=$isOutgoing,speaker=$speakerOn)")
        } catch (e: Exception) {
            Log.w(TAG, "Failed setting audio manager mode: ${e.message}")
        }
    }

    /**
     * Prepare audio hardware cleanly for Watch-Party co-watch rooms without forcing VoIP earpiece mode.
     */
    fun ensureWatchPartyAudioReady(context: Context, speakerOn: Boolean = true) {
        try {
            hasActiveSession.set(false)
            currentRoomId = ""
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            abandonVoiceAudioFocus(audioManager)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try { audioManager.clearCommunicationDevice() } catch (_: Throwable) {}
            }
            if (audioManager.mode != AudioManager.MODE_NORMAL) {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speakerOn
            audioManager.isMicrophoneMute = false
            ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
            logAudioState(context, "ensureWatchPartyAudioReady(speaker=$speakerOn)")
        } catch (e: Throwable) {
            Log.w(TAG, "ensureWatchPartyAudioReady warning: ${e.message}")
        }
    }

    /**
     * Re-check audio capture cleanly after RECORD_AUDIO permission grant
     */
    fun ensureAudioCaptureStarted(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        try {
            audioManager?.isMicrophoneMute = false
            if (hasActiveSession.get()) {
                if (audioManager != null && audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                applyCommunicationRouting(audioManager, isSpeaker.get())
            } else {
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
            }
            logAudioState(context, "ensureAudioCaptureStarted")
        } catch (_: Exception) {}
    }

    /**
     * Mute / Unmute local microphone
     */
    fun setMute(muted: Boolean) {
        isMuted.set(muted)
        ZegoCallManager.setMicrophoneMute(muted)
    }

    /**
     * Switch Speaker / Earpiece
     */
    fun setSpeaker(context: Context, speaker: Boolean) {
        isSpeaker.set(speaker)
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (hasActiveSession.get()) {
                applyCommunicationRouting(audioManager, speaker)
            } else if (audioManager != null) {
                audioManager.isMicrophoneMute = false
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = speaker
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
            }
            logAudioState(context, "setSpeaker($speaker)")
        } catch (_: Throwable) {}
        ZegoCallManager.setSpeakerEnabled(context, speaker)
    }

    /**
     * Stop and release audio device settings
     */
    fun stopVoipSession(context: Context) {
        hasActiveSession.set(false)
        isMuted.set(false)
        isSpeaker.set(false)
        currentRoomId = ""

        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            abandonVoiceAudioFocus(audioManager)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try { audioManager?.clearCommunicationDevice() } catch (_: Throwable) {}
            }
            audioManager?.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = false
            audioManager?.isMicrophoneMute = false
            logAudioState(context, "stopVoipSession")
        } catch (_: Exception) {}
    }
}
