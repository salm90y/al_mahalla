package com.almahala.netplay.core
import android.widget.*
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.util.Log

/** * High-performance, low-latency Native Audio Output for Al-Mahala. * Streams 44.1kHz 16-bit Stereo PCM samples directly from Libretro C++ audio ring-buffer. */class AlMahalaAudioPlayer {
    private var audioTrack: AudioTrack? = null
    @Volatile private var isPlaying = false
    private var audioThread: Thread? = null
    private val pcmBuffer = ShortArray(1024)
var currentVolume: Float = 1.0f
        private set
    var isMuted: Boolean = false
        private set
    @Synchronized
fun start() {
        if (isPlaying) return
        try {
            NativeCoreBridge.safeResetAudio()
            val minBufSize = AudioTrack.getMinBufferSize(
                44100,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val targetBufSize = (minBufSize * 2).coerceIn(8192, 24576)
            val track = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val builder = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(44100)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(targetBufSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
                builder.build()
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    android.media.AudioManager.STREAM_MUSIC,
                    44100,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    targetBufSize,
                    AudioTrack.MODE_STREAM
                )
            }
            track.play()
            audioTrack = track
            isPlaying = true
            audioThread = Thread({
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (_: Throwable) {}
                while (isPlaying) {
                    val readCount = NativeCoreBridge.safeReadAudio(pcmBuffer, pcmBuffer.size)
                    if (readCount > 0) {
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                audioTrack?.write(pcmBuffer, 0, readCount, AudioTrack.WRITE_BLOCKING)
                            } else {
                                audioTrack?.write(pcmBuffer, 0, readCount)
                            }
                        } catch (e: Throwable) {
                            Log.e(TAG, "Audio write error", e)
                        }
                    } else {
                        try {
                            Thread.sleep(2)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
            }, "AlMahala-AudioStream").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
            Log.i(TAG, "Al-Mahala low-latency Audio engine started (44.1kHz Stereo, buf=$targetBufSize)")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize audio engine", t)
        }
    }
fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0.0f, 1.0f)
        currentVolume = clamped
        NativeCoreBridge.safeSetVolume(clamped)
    }
fun setMuted(muted: Boolean) {
        isMuted = muted
        NativeCoreBridge.safeSetMute(muted)
    }
    @Synchronized
fun stop() {
        isPlaying = false
        val t = audioThread
        audioThread = null
        t?.interrupt()
        try {
            if (t != null && Thread.currentThread() !== t) {
                t.join(250)
            }
        } catch (_: InterruptedException) {}
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack release notice", t)
        }
        audioTrack = null
        NativeCoreBridge.safeResetAudio()
        Log.i(TAG, "Al-Mahala Audio engine stopped")
    }
    companion object {
        private const val TAG = "AlMahalaAudioPlayer"
    }}

typealias PS1AudioPlayer = AlMahalaAudioPlayer