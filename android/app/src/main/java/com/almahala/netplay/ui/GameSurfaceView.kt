package com.almahala.netplay.ui
import android.widget.*
import android.content.Context
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.almahala.netplay.core.NativeCoreBridge

/** * Clean fullscreen hardware-accelerated surface for PS1 video output. * Native surface calls are guarded so the launcher cannot crash on devices * where the native library is unavailable. */class GameSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {
    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        runCatching { setZOrderMediaOverlay(true) }
        runCatching { setSecure(com.almahala.netplay.AppSettingsManager.isScreenshotBlock(context)) }
        if (runCatching { holder.surface?.isValid == true }.getOrDefault(false)) {
            NativeCoreBridge.safeSetSurface(holder.surface)
        }
    }
override fun surfaceCreated(holder: SurfaceHolder) {
        runCatching { setSecure(com.almahala.netplay.AppSettingsManager.isScreenshotBlock(context)) }
        NativeCoreBridge.safeSetSurface(holder.surface)
    }
override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        NativeCoreBridge.safeSetSurface(holder.surface)
    }
override fun surfaceDestroyed(holder: SurfaceHolder) {
        NativeCoreBridge.safeClearSurface(holder.surface)
    }}