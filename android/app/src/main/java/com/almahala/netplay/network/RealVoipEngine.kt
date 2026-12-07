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
                        .setAcceptsDelayedFocusGain(false)
                        .setOnAudioFocusChangeListener(focusChangeListener)
                        .build()
                }
                (audioFocusRequest as? AudioFocusRequest)?.let { audioManager.requestAudioFocus(it) }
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

    private fun applyCommunicationRouting(audioManager: AudioManager?, speaker: Boolean) {
        if (audioManager == null) return
        try {
            if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetType = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                val preferred = devices.firstOrNull { it.type == targetType }
                    ?: if (speaker) devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } else devices.firstOrNull()
                if (preferred != null && audioManager.communicationDevice?.id != preferred.id) {
                    audioManager.setCommunicationDevice(preferred)
                }
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = speaker
        } catch (e: Throwable) {
            Log.w(TAG, "Communication routing warning: ${e.message}")
        }
    }

    /**
     * Start voice session once per roomId: avoids resetting AudioManager mid-call.
     */
    fun startVoipSession(
        context: Context,
        roomId: String,
        isOutgoing: Boolean,
        speakerOn: Boolean = true
    ) {
        if (hasActiveSession.get() && currentRoomId == roomId && roomId.isNotEmpty()) {
            return
        }
        currentRoomId = roomId
        hasActiveSession.set(true)
        isSpeaker.set(speakerOn)
        isMuted.set(false)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        requestVoiceAudioFocus(audioManager)
        try {
            applyCommunicationRouting(audioManager, speakerOn)
            audioManager?.isMicrophoneMute = false
        } catch (e: Exception) {
            Log.w(TAG, "Failed setting audio manager mode: ${e.message}")
        }
    }

    /**
     * Re-check audio state cleanly after RECORD_AUDIO permission grant
     */
    fun ensureAudioCaptureStarted(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        requestVoiceAudioFocus(audioManager)
        try {
            applyCommunicationRouting(audioManager, isSpeaker.get())
            audioManager?.isMicrophoneMute = isMuted.get()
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
        ZegoCallManager.setSpeakerEnabled(context, speaker)
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            applyCommunicationRouting(audioManager, speaker)
        } catch (e: Exception) {
            Log.w(TAG, "Set speaker error: ${e.message}")
        }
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
        } catch (_: Exception) {}
    }
}
