package com.almahala.netplay.network

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * RealVoipEngine: Lightweight session state tracker that lets Zego Express SDK
 * exclusively own Android AudioManager (ZegoAudioDeviceMode.COMMUNICATION) without fighting it.
 */
object RealVoipEngine {
    private const val TAG = "RealVoipEngine"

    private val isMuted = AtomicBoolean(false)
    private val isSpeaker = AtomicBoolean(true)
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
                "[AUDIO-DIAG] $stage: micPerm=$hasMicPerm mode=${am.mode} micMute=${am.isMicrophoneMute} speaker=$spk commDev=$commDev voiceVol=$voiceVol/$voiceMax musicVol=$musicVol/$musicMax"
            )
        } catch (_: Throwable) {}
    }

    /**
     * Prepare call session state cleanly while letting Zego Express SDK manage AudioManager routing.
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
            audioManager?.isMicrophoneMute = false
            ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.80f)
            logAudioState(context, "startVoipSession(outgoing=$isOutgoing,speaker=$speakerOn)")
        } catch (e: Exception) {
            Log.w(TAG, "startVoipSession warning: ${e.message}")
        }
    }

    /**
     * Never override AudioManager.mode to MODE_NORMAL or call clearCommunicationDevice() here —
     * Zego Express SDK owns AudioManager under ZegoAudioDeviceMode.COMMUNICATION.
     */
    fun ensureWatchPartyAudioReady(context: Context, speakerOn: Boolean = true) {
        try {
            hasActiveSession.set(false)
            currentRoomId = ""
            isSpeaker.set(speakerOn)
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null) {
                audioManager.isMicrophoneMute = false
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.75f)
                ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
            }
            logAudioState(context, "ensureWatchPartyAudioReady(speaker=$speakerOn)")
        } catch (e: Throwable) {
            Log.w(TAG, "ensureWatchPartyAudioReady warning: ${e.message}")
        }
    }

    /**
     * Unmute hardware mic and confirm audible volumes without fighting Zego AudioManager ownership.
     */
    fun ensureAudioCaptureStarted(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        try {
            audioManager?.isMicrophoneMute = false
            ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_VOICE_CALL, 0.75f)
            ensureStreamVolumeAudible(audioManager, AudioManager.STREAM_MUSIC, 0.75f)
            logAudioState(context, "ensureAudioCaptureStarted")
        } catch (_: Exception) {}
    }

    /**
     * Mute / Unmute local microphone via ZegoCallManager.
     */
    fun setMute(muted: Boolean) {
        isMuted.set(muted)
        ZegoCallManager.setMicrophoneMute(muted)
    }

    /**
     * Switch Speaker / Earpiece cleanly via Zego Express SDK.
     */
    fun setSpeaker(context: Context, speaker: Boolean) {
        isSpeaker.set(speaker)
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.isMicrophoneMute = false
            logAudioState(context, "setSpeaker($speaker)")
        } catch (_: Throwable) {}
        ZegoCallManager.setSpeakerEnabled(context, speaker)
    }

    /**
     * Release focus cleanly when leaving a session, without clobbering active Watch-Party Zego rooms.
     */
    fun stopVoipSession(context: Context) {
        hasActiveSession.set(false)
        isMuted.set(false)
        isSpeaker.set(false)
        currentRoomId = ""

        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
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
            logAudioState(context, "stopVoipSession")
        } catch (_: Exception) {}
    }
}
