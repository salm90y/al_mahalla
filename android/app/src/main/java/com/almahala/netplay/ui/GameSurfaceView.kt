package com.almahala.netplay.ui
import android.widget.*
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.almahala.netplay.core.NativeCoreBridge

/** * Clean fullscreen hardware-accelerated surface for retro video output. * Forwards direct stylus/touch coordinates to the native bridge only when enabled (e.g. Nintendo DS). */class GameSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {
    @Volatile var isTouchPointerEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) NativeCoreBridge.safeResetPointer()
        }
    private var lastNormX: Float = 0.5f
    private var lastNormY: Float = 0.5f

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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isTouchPointerEnabled) return super.onTouchEvent(event)
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val nx = (event.x / w).coerceIn(0f, 1f)
                val ny = (event.y / h).coerceIn(0f, 1f)
                lastNormX = nx
                lastNormY = ny
                NativeCoreBridge.safeSetPointer(nx, ny, true)
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                NativeCoreBridge.safeSetPointer(lastNormX, lastNormY, false)
                true
            }
            else -> super.onTouchEvent(event)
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
        NativeCoreBridge.safeResetPointer()
        NativeCoreBridge.safeClearSurface(holder.surface)
    }
}