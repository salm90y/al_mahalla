package com.almahala.netplay.network

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * RealVoipEngine: Audio device coordinator for voice and video calling.
 * Cooperates with Zego Express Calling Engine for hardware AEC, NS, and ultra-low latency audio.
 */
object RealVoipEngine {
    private const val TAG = "RealVoipEngine"

    private val isMuted = AtomicBoolean(false)
    private val isSpeaker = AtomicBoolean(false)
    private var currentRoomId: String = ""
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

    /**
     * Start voice session: configure AudioManager and coordinate with Zego
     */
    fun startVoipSession(
        context: Context,
        roomId: String,
        isOutgoing: Boolean,
        speakerOn: Boolean = true
    ) {
        currentRoomId = roomId
        isSpeaker.set(speakerOn)
        isMuted.set(false)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        requestVoiceAudioFocus(audioManager)
        try {
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = speakerOn
            audioManager?.isMicrophoneMute = false
        } catch (e: Exception) {
            Log.w(TAG, "Failed setting audio manager mode: ${e.message}")
        }
    }

    /**
     * Re-check audio state
     */
    fun ensureAudioCaptureStarted(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        requestVoiceAudioFocus(audioManager)
        try {
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager?.isMicrophoneMute = isMuted.get()
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = isSpeaker.get()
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
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = speaker
        } catch (e: Exception) {
            Log.w(TAG, "Set speaker error: ${e.message}")
        }
    }

    /**
     * Stop and release audio device settings
     */
    fun stopVoipSession(context: Context) {
        isMuted.set(false)
        isSpeaker.set(false)
        currentRoomId = ""

        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            abandonVoiceAudioFocus(audioManager)
            audioManager?.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = false
            audioManager?.isMicrophoneMute = false
        } catch (_: Exception) {}
    }
}
