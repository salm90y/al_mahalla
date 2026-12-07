package com.almahala.netplay.network

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminScreenCaptureService : Service() {

    companion object {
        const val ACTION_SCREENSHOT = "com.almahala.netplay.ACTION_ADMIN_SCREENSHOT"
        const val ACTION_START_RECORDING = "com.almahala.netplay.ACTION_ADMIN_START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.almahala.netplay.ACTION_ADMIN_STOP_RECORDING"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "almahala_admin_capture"
        private const val NOTIF_ID = 9412
        private const val FOLDER_NAME = "AlMahala"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var pendingTempVideoFile: File? = null
    private var isStoppingRecording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        if (action == ACTION_STOP_RECORDING) {
            stopScreenRecordingAndSave()
            return START_NOT_STICKY
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || data == null) {
            AdminScreenCaptureManager.isCapturingScreenshotState.value = false
            AdminScreenCaptureManager.isRecordingState.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        promoteToForeground(isRecording = (action == ACTION_START_RECORDING))

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching { mpm?.getMediaProjection(resultCode, data) }.getOrNull()
        if (projection == null) {
            AdminScreenCaptureManager.isCapturingScreenshotState.value = false
            AdminScreenCaptureManager.isRecordingState.value = false
            showToast("تعذر بدء التقاط الشاشة")
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        releaseCaptureResources()
        mediaProjection = projection
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    if (AdminScreenCaptureManager.isRecordingState.value && !isStoppingRecording) {
                        stopScreenRecordingAndSave()
                    } else {
                        releaseCaptureResources()
                        stopSelfCleanly()
                    }
                }
            }
        }, mainHandler)

        if (action == ACTION_SCREENSHOT) {
            mainHandler.postDelayed({ captureSingleScreenshot(projection) }, 260L)
        } else if (action == ACTION_START_RECORDING) {
            startScreenRecording(projection)
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(isRecording: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm?.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "تصوير وتسجيل الشاشة للإدارة",
                    NotificationManager.IMPORTANCE_LOW
                )
                nm?.createNotificationChannel(ch)
            }
        }
        val openIntent = Intent(this, DashboardActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("المحلة • أدوات المدير")
            .setContentText(if (isRecording) "جاري تسجيل الشاشة وحفظها في مجلد التطبيق..." else "جاري التقاط لقطة شاشة...")
            .setOngoing(true)
            .setContentIntent(openPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (isRecording) {
            val stopIntent = Intent(this, AdminScreenCaptureService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            val stopPending = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "إيقاف وحفظ", stopPending)
        }

        val notif: Notification = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun getScreenMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay?.getRealMetrics(dm)
        val width = (dm.widthPixels.coerceAtLeast(720) / 2) * 2
        val height = (dm.heightPixels.coerceAtLeast(1280) / 2) * 2
        val density = dm.densityDpi.coerceAtLeast(160)
        return Triple(width, height, density)
    }

    private fun captureSingleScreenshot(projection: MediaProjection) {
        val (width, height, density) = getScreenMetrics()
        var captured = false
        try {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ imgReader ->
                if (captured) return@setOnImageAvailableListener
                val image = runCatching { imgReader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                captured = true
                try {
                    val planes = image.planes
                    val buffer = planes[0].buffer
                    val pixelStride = planes[0].pixelStride
                    val rowStride = planes[0].rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val rawBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    rawBitmap.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                    if (rawBitmap !== cropped) rawBitmap.recycle()

                    val saved = saveBitmapToAppFolder(cropped)
                    cropped.recycle()
                    if (saved) {
                        showToast("تم حفظ لقطة الشاشة في مجلد $FOLDER_NAME")
                    } else {
                        showToast("فشل حفظ لقطة الشاشة")
                    }
                } catch (_: Throwable) {
                    showToast("تعذر معالجة لقطة الشاشة")
                } finally {
                    runCatching { image.close() }
                    AdminScreenCaptureManager.isCapturingScreenshotState.value = false
                    releaseCaptureResources()
                    stopSelfCleanly()
                }
            }, mainHandler)

            virtualDisplay = projection.createVirtualDisplay(
                "AlMahalaAdminScreenshot",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )

            mainHandler.postDelayed({
                if (!captured) {
                    AdminScreenCaptureManager.isCapturingScreenshotState.value = false
                    showToast("انتهت مهلة التقاط الشاشة")
                    releaseCaptureResources()
                    stopSelfCleanly()
                }
            }, 4000L)
        } catch (_: Throwable) {
            AdminScreenCaptureManager.isCapturingScreenshotState.value = false
            showToast("تعذر بدء التقاط الشاشة")
            releaseCaptureResources()
            stopSelfCleanly()
        }
    }

    private fun startScreenRecording(projection: MediaProjection) {
        val (rawWidth, rawHeight, density) = getScreenMetrics()
        // Cap recording dimensions smoothly so all device H.264 encoders succeed reliably
        val maxSide = 1280
        val scale = minOf(1f, maxSide.toFloat() / maxOf(rawWidth, rawHeight).toFloat())
        val recW = ((rawWidth * scale).toInt() / 2) * 2
        val recH = ((rawHeight * scale).toInt() / 2) * 2

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tempFile = File(cacheDir, "AlMahala_Rec_$stamp.mp4")
        pendingTempVideoFile = tempFile

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        fun initRecorder(withAudio: Boolean): MediaRecorder {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            if (withAudio) {
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            }
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(tempFile.absolutePath)
            recorder.setVideoSize(recW, recH)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) {
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioEncodingBitRate(128_000)
                recorder.setAudioSamplingRate(44_100)
            }
            recorder.setVideoEncodingBitRate(4_500_000)
            recorder.setVideoFrameRate(30)
            recorder.prepare()
            return recorder
        }

        try {
            mediaRecorder = try {
                initRecorder(withAudio = hasAudioPerm)
            } catch (_: Throwable) {
                runCatching { mediaRecorder?.release() }
                initRecorder(withAudio = false)
            }

            virtualDisplay = projection.createVirtualDisplay(
                "AlMahalaAdminScreenRecord",
                recW,
                recH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                mediaRecorder!!.surface,
                null,
                mainHandler
            )
            mediaRecorder?.start()
            AdminScreenCaptureManager.isRecordingState.value = true
            showToast("بدأ تسجيل الشاشة...")
        } catch (_: Throwable) {
            AdminScreenCaptureManager.isRecordingState.value = false
            showToast("تعذر بدء تسجيل الفيديو")
            releaseCaptureResources()
            stopSelfCleanly()
        }
    }

    private fun stopScreenRecordingAndSave() {
        if (isStoppingRecording) return
        isStoppingRecording = true
        AdminScreenCaptureManager.isRecordingState.value = false

        try {
            mediaRecorder?.stop()
        } catch (_: Throwable) {}
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Throwable) {}
        mediaRecorder = null

        val temp = pendingTempVideoFile
        pendingTempVideoFile = null
        releaseCaptureResources()

        if (temp != null && temp.exists() && temp.length() > 1024L) {
            val saved = saveVideoFileToAppFolder(temp)
            runCatching { temp.delete() }
            if (saved) {
                showToast("تم حفظ تسجيل الفيديو في مجلد $FOLDER_NAME")
            } else {
                showToast("فشل حفظ ملف الفيديو")
            }
        } else {
            runCatching { temp?.delete() }
            showToast("التسجيل قصير جداً أو لم يكتمل")
        }
        isStoppingRecording = false
        stopSelfCleanly()
    }

    private fun saveBitmapToAppFolder(bitmap: Bitmap): Boolean {
        val fileName = "AlMahala_IMG_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER_NAME")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                contentResolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return false
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER_NAME)
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun saveVideoFileToAppFolder(sourceFile: File): Boolean {
        val fileName = "AlMahala_VID_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out)
                    }
                } ?: return false
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER_NAME)
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                FileInputStream(sourceFile).use { input ->
                    FileOutputStream(outFile).use { out ->
                        input.copyTo(out)
                    }
                }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun releaseCaptureResources() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
    }

    private fun stopSelfCleanly() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun showToast(msg: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        AdminScreenCaptureManager.isRecordingState.value = false
        AdminScreenCaptureManager.isCapturingScreenshotState.value = false
        releaseCaptureResources()
        super.onDestroy()
    }
}
