package com.almahala.netplay.ui
import android.widget.*
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** * Lightweight hardware camera helper for zero-lag local participant video feed. * Utilizes hardware Camera2 API on a dedicated thread to ensure zero impact on the PS1 emulator core. */class RoomCameraHelper(private val context: Context) {
    companion object {
        private const val TAG = "RoomCameraHelper"
    }
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var isFrontFacing = true
    private var previewWidth = 640
    private var previewHeight = 480
    private var sensorOrientation = 90
    val isCameraOn = AtomicBoolean(false)
    var onCameraToggled: ((isOn: Boolean) -> Unit)? = null
    var onFacingSwitched: ((isFront: Boolean) -> Unit)? = null
    private fun startBackgroundThread() {
        if (backgroundThread == null) {
            backgroundThread = HandlerThread("CameraBackground").apply { start() }
            backgroundHandler = Handler(backgroundThread!!.looper)
        }
    }
    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping background thread: ${e.message}")
        }
    }
    private fun configureTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0 || previewWidth <= 0 || previewHeight <= 0) return
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            @Suppress("DEPRECATION")
            val rotation = wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
            val matrix = Matrix()
            val centerX = viewWidth / 2f
            val centerY = viewHeight / 2f

            val isSwapped = (sensorOrientation == 90 || sensorOrientation == 270)
            val isLandscapeDisplay = (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270)
            val effectiveW: Float
            val effectiveH: Float
            if (isLandscapeDisplay) {
                effectiveW = if (isSwapped) previewWidth.toFloat() else previewHeight.toFloat()
                effectiveH = if (isSwapped) previewHeight.toFloat() else previewWidth.toFloat()
            } else {
                effectiveW = if (isSwapped) previewHeight.toFloat() else previewWidth.toFloat()
                effectiveH = if (isSwapped) previewWidth.toFloat() else previewHeight.toFloat()
            }

            if (isLandscapeDisplay) {
                val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
                val bufferRect = RectF(0f, 0f, previewHeight.toFloat(), previewWidth.toFloat())
                bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
                matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
                val scale = minOf(
                    viewHeight.toFloat() / previewHeight.toFloat(),
                    viewWidth.toFloat() / previewWidth.toFloat()
                )
                matrix.postScale(scale, scale, centerX, centerY)
                matrix.postRotate((90 * (rotation - 2)).toFloat(), centerX, centerY)
            } else {
                val imageAspect = effectiveW / effectiveH
                val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
                val scaleX: Float
                val scaleY: Float
                if (imageAspect > viewAspect) {
                    scaleX = 1f
                    scaleY = viewAspect / imageAspect
                } else {
                    scaleX = imageAspect / viewAspect
                    scaleY = 1f
                }
                matrix.setScale(scaleX, scaleY, centerX, centerY)
                if (rotation == Surface.ROTATION_180) {
                    matrix.postRotate(180f, centerX, centerY)
                }
            }
            textureView.setTransform(matrix)
        } catch (e: Exception) {
            Log.w(TAG, "configureTransform warning: ${e.message}")
        }
    }
    @SuppressLint("MissingPermission")
    fun startCamera(textureView: TextureView, front: Boolean = isFrontFacing) {
        isFrontFacing = front
        startBackgroundThread()
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                openCamera(textureView)
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                configureTransform(textureView, width, height)
            }
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                closeCamera()
                return true
            }
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
        if (textureView.isAvailable) {
            openCamera(textureView)
        }
    }
    @SuppressLint("MissingPermission")
    private fun openCamera(textureView: TextureView) {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        try {
            val facingTarget = if (isFrontFacing) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            var targetCameraId: String? = null
            for (id in manager.cameraIdList) {
                val characteristics = manager.getCameraCharacteristics(id)
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == facingTarget) {
                    targetCameraId = id
                    break
                }
            }
            if (targetCameraId == null && manager.cameraIdList.isNotEmpty()) {
                targetCameraId = manager.cameraIdList[0]
            }
            if (targetCameraId == null) {
                Log.w(TAG, "No suitable camera found")
                return
            }
            try {
                val chars = manager.getCameraCharacteristics(targetCameraId)
                sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            } catch (_: Exception) {}
            manager.openCamera(targetCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    isCameraOn.set(true)
                    createCameraPreviewSession(camera, textureView)
                    onCameraToggled?.invoke(true)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    isCameraOn.set(false)
                    onCameraToggled?.invoke(false)
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    isCameraOn.set(false)
                    onCameraToggled?.invoke(false)
                    Log.e(TAG, "Camera error: $error")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open camera: ${e.message}", e)
            isCameraOn.set(false)
            onCameraToggled?.invoke(false)
        }
    }
    private fun createCameraPreviewSession(camera: CameraDevice, textureView: TextureView) {
        try {
            captureSession?.close()
            captureSession = null

            val surfaceTexture = textureView.surfaceTexture ?: return
            var chosenWidth = 640
            var chosenHeight = 480
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            if (manager != null) {
                try {
                    val characteristics = manager.getCameraCharacteristics(camera.id)
                    sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: sensorOrientation
                    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    val supportedSizes = map?.getOutputSizes(SurfaceTexture::class.java)
                    if (!supportedSizes.isNullOrEmpty()) {
                        val ideal = supportedSizes
                            .filter { it.width in 480..960 && it.height in 360..720 }
                            .maxByOrNull { it.width * it.height }
                            ?: supportedSizes.firstOrNull { it.width <= 960 && it.height <= 720 }
                            ?: supportedSizes.last()
                        chosenWidth = ideal.width
                        chosenHeight = ideal.height
                    }
                } catch (_: Exception) {}
            }
            previewWidth = chosenWidth
            previewHeight = chosenHeight
            surfaceTexture.setDefaultBufferSize(chosenWidth, chosenHeight)
            textureView.post { configureTransform(textureView, textureView.width, textureView.height) }
            val surface = Surface(surfaceTexture)
            val previewRequestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    captureSession = session
                    try {
                        session.setRepeatingRequest(previewRequestBuilder.build(), null, backgroundHandler)
                    } catch (e: Exception) {
                        Log.e(TAG, "Capture session repeating request error: ${e.message}")
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "Camera capture session configuration failed")
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "Error creating camera preview: ${e.message}", e)
        }
    }
    fun switchCameraFacing(textureView: TextureView) {
        closeCamera()
        isFrontFacing = !isFrontFacing
        onFacingSwitched?.invoke(isFrontFacing)
        startCamera(textureView, isFrontFacing)
    }
fun closeCamera() {
        try {
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            isCameraOn.set(false)
            stopBackgroundThread()
            onCameraToggled?.invoke(false)
        } catch (e: Exception) {
            Log.e(TAG, "Error closing camera: ${e.message}")
        }
    }}