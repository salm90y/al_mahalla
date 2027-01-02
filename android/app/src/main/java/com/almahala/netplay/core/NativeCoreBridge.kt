package com.almahala.netplay.core
import android.widget.*
import android.util.Log
import android.view.Surface
import java.lang.ref.WeakReference

object NativeCoreBridge {
    private const val TAG = "NativeCoreBridge"
    @Volatile private var libraryLoaded = false
    @Volatile private var loadAttempted = false
    @Volatile private var activeSurfaceRef: WeakReference<Surface>? = null
    @Synchronized
fun ensureLoaded(): Boolean {
        if (libraryLoaded) return true
        if (loadAttempted) return false
        loadAttempted = true
        return try {
            try {
                System.loadLibrary("almahala_netplay_core")
            } catch (_: Throwable) {
                System.loadLibrary("ps1_netplay_core")
            }
            libraryLoaded = true
            Log.i(TAG, "Native bridge loaded")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Native bridge unavailable", t)
            false
        }
    }
fun isAvailable(): Boolean = libraryLoaded
    external fun nativeSetDirectories(systemPath: String, savePath: String): Boolean
    external fun nativeLoadCore(corePath: String): Boolean
    external fun nativeLoadGame(gamePath: String): Boolean
    external fun nativeGetLastError(): String
    external fun nativeRunFrame(p1Mask: Int, p2Mask: Int)
    external fun nativeUnloadGame()
    external fun nativeResetGame()
    external fun nativeSetSurface(surface: Surface?)
    external fun nativeSaveState(): ByteArray?
    external fun nativeLoadState(stateBytes: ByteArray): Boolean
    external fun nativeSetAudioVolume(volume: Float)
    external fun nativeSetAudioMute(muted: Boolean)
    external fun nativeReadAudio(outBuffer: ShortArray, maxSamples: Int): Int
    external fun nativeResetAudio()
    external fun nativeSetMirrorCaptureEnabled(enabled: Boolean)
    external fun nativeGrabMirrorFrameRgb565(outDims: IntArray): ByteArray?
    external fun nativeSetVideoQuality(qualityMode: Int)
    external fun nativeSetPspOptions(resScale: Int, frameSkip: Int, aniso: Int, texScale: Int)
    external fun nativeGetCoreFps(): Double
    external fun nativeSetFillScreenMode(fill: Boolean)
    external fun nativeSetPointer(normX: Float, normY: Float, pressed: Boolean)
    external fun nativeSetNdsOptions(layoutMode: Int, screenGap: Int, consoleMode: Int, micBlow: Boolean, lidClosed: Boolean)
    external fun nativeIsNdsCore(): Boolean
fun safeSetDirectories(systemPath: String, savePath: String): Boolean =
        if (ensureLoaded()) runCatching { nativeSetDirectories(systemPath, savePath) }.getOrElse {
            Log.e(TAG, "nativeSetDirectories failed", it); false
        } else false
    fun safeLoadCore(corePath: String): Boolean =
        if (ensureLoaded()) runCatching { nativeLoadCore(corePath) }.getOrElse {
            Log.e(TAG, "nativeLoadCore failed", it); false
        } else false
    fun safeLoadGame(gamePath: String): Boolean =
        if (ensureLoaded()) runCatching {
            val ok = nativeLoadGame(gamePath)
            if (ok) safeReattachActiveSurface()
            ok
        }.getOrElse {
            Log.e(TAG, "nativeLoadGame failed", it); false
        } else false
    fun lastError(): String =
        if (ensureLoaded()) runCatching { nativeGetLastError() }.getOrDefault("") else "Native bridge unavailable"
    fun safeRunFrame(p1Mask: Int, p2Mask: Int) {
        if (libraryLoaded) runCatching { nativeRunFrame(p1Mask, p2Mask) }
            .onFailure { Log.e(TAG, "nativeRunFrame failed", it) }
    }
fun safeUnloadGame() {
        if (libraryLoaded) runCatching { nativeUnloadGame() }
            .onFailure { Log.e(TAG, "nativeUnloadGame failed", it) }
    }
    fun safeResetGame() {
        if (libraryLoaded) runCatching { nativeResetGame() }
            .onFailure { Log.e(TAG, "nativeResetGame failed", it) }
    }
fun safeSetSurface(surface: Surface?) {
        if (surface != null) {
            activeSurfaceRef = WeakReference(surface)
        } else {
            activeSurfaceRef = null
        }
        if (libraryLoaded) runCatching { nativeSetSurface(surface) }
            .onFailure { Log.e(TAG, "nativeSetSurface failed", it) }
    }
    fun safeClearSurface(surface: Surface?) {
        val current = activeSurfaceRef?.get()
        // Never let a stale destroyed SurfaceView wipe out a newly attached active Surface!
        if (surface != null && current != null && current !== surface) return
        activeSurfaceRef = null
        if (libraryLoaded) runCatching { nativeSetSurface(null) }
            .onFailure { Log.e(TAG, "nativeSetSurface(null) failed", it) }
    }
    fun safeReattachActiveSurface() {
        val current = activeSurfaceRef?.get()
        if (current != null && runCatching { current.isValid }.getOrDefault(false) && libraryLoaded) {
            runCatching { nativeSetSurface(current) }
                .onFailure { Log.e(TAG, "safeReattachActiveSurface failed", it) }
        }
    }
fun safeSaveState(): ByteArray? =
        if (libraryLoaded) runCatching { nativeSaveState() }.getOrNull() else null
    fun safeLoadState(stateBytes: ByteArray): Boolean =
        if (libraryLoaded) runCatching { nativeLoadState(stateBytes) }.getOrDefault(false) else false
    fun safeSetVolume(volume: Float) {
        if (libraryLoaded) runCatching { nativeSetAudioVolume(volume) }
            .onFailure { Log.e(TAG, "nativeSetAudioVolume failed", it) }
    }
fun safeSetMute(muted: Boolean) {
        if (libraryLoaded) runCatching { nativeSetAudioMute(muted) }
            .onFailure { Log.e(TAG, "nativeSetAudioMute failed", it) }
    }
fun safeReadAudio(outBuffer: ShortArray, maxSamples: Int): Int =
        if (libraryLoaded) runCatching { nativeReadAudio(outBuffer, maxSamples) }.getOrDefault(0) else 0
    fun safeResetAudio() {
        if (libraryLoaded) runCatching { nativeResetAudio() }
            .onFailure { Log.e(TAG, "nativeResetAudio failed", it) }
    }
    fun safeSetMirrorCaptureEnabled(enabled: Boolean) {
        if (libraryLoaded) runCatching { nativeSetMirrorCaptureEnabled(enabled) }
            .onFailure { Log.e(TAG, "nativeSetMirrorCaptureEnabled failed", it) }
    }
    fun safeGrabMirrorFrameRgb565(outDims: IntArray): ByteArray? =
        if (libraryLoaded) runCatching { nativeGrabMirrorFrameRgb565(outDims) }.getOrNull() else null
    fun safeSetVideoQuality(qualityMode: Int) {
        if (ensureLoaded()) runCatching { nativeSetVideoQuality(qualityMode.coerceIn(0, 2)) }
            .onFailure { Log.e(TAG, "nativeSetVideoQuality failed", it) }
    }
    fun safeSetPspOptions(resScale: Int, frameSkip: Int, aniso: Int, texScale: Int) {
        if (ensureLoaded()) runCatching {
            nativeSetPspOptions(
                resScale.coerceIn(0, 4),
                frameSkip.coerceIn(0, 3),
                aniso,
                texScale.coerceIn(1, 3)
            )
        }.onFailure { Log.e(TAG, "nativeSetPspOptions failed", it) }
    }
    fun safeGetCoreFps(): Double =
        if (libraryLoaded) runCatching {
            val fps = nativeGetCoreFps()
            if (fps in 20.0..65.0) fps else 60.0
        }.getOrDefault(60.0) else 60.0
    fun safeSetFillScreenMode(fill: Boolean) {
        if (libraryLoaded) runCatching { nativeSetFillScreenMode(fill) }
            .onFailure { Log.e(TAG, "nativeSetFillScreenMode failed", it) }
    }
    fun safeSetPointer(normX: Float, normY: Float, pressed: Boolean) {
        if (libraryLoaded) runCatching {
            nativeSetPointer(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f), pressed)
        }.onFailure { Log.e(TAG, "nativeSetPointer failed", it) }
    }
    fun safeResetPointer() {
        if (libraryLoaded) runCatching { nativeSetPointer(0f, 0f, false) }
    }
    fun safeSetNdsOptions(
        layoutMode: Int,
        screenGap: Int = 0,
        consoleMode: Int = 0,
        micBlow: Boolean = false,
        lidClosed: Boolean = false
    ) {
        if (ensureLoaded()) runCatching {
            nativeSetNdsOptions(
                layoutMode.coerceIn(0, 7),
                screenGap.coerceIn(0, 90),
                if (consoleMode == 1) 1 else 0,
                micBlow,
                lidClosed
            )
        }.onFailure { Log.e(TAG, "nativeSetNdsOptions failed", it) }
    }
    fun safeIsNdsCore(): Boolean =
        if (libraryLoaded) runCatching { nativeIsNdsCore() }.getOrDefault(false) else false
}