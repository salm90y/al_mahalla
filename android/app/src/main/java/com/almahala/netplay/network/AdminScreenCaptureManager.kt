package com.almahala.netplay.network

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.almahala.netplay.AppSettingsManager

object AdminScreenCaptureManager {
    const val MODE_SCREENSHOT = "screenshot"
    const val MODE_RECORD = "record"

    val isRecordingState = mutableStateOf(false)
    val isCapturingScreenshotState = mutableStateOf(false)

    @Volatile
    private var pendingMode: String = MODE_SCREENSHOT

    @Volatile
    private var projectionLauncher: ((Intent) -> Unit)? = null

    fun attachProjectionLauncher(launcher: ((Intent) -> Unit)?) {
        projectionLauncher = launcher
    }

    fun requestScreenshot(context: Context) {
        if (!AppSettingsManager.isCurrentUserAdminOrManager(context)) {
            Toast.makeText(context, "هذه الميزة مخصصة لمدير التطبيق فقط", Toast.LENGTH_SHORT).show()
            return
        }
        if (isCapturingScreenshotState.value) {
            Toast.makeText(context, "جاري التقاط الشاشة...", Toast.LENGTH_SHORT).show()
            return
        }
        launchProjectionConsent(context, MODE_SCREENSHOT)
    }

    fun toggleRecording(context: Context) {
        if (!AppSettingsManager.isCurrentUserAdminOrManager(context)) {
            Toast.makeText(context, "هذه الميزة مخصصة لمدير التطبيق فقط", Toast.LENGTH_SHORT).show()
            return
        }
        if (isRecordingState.value) {
            val stopIntent = Intent(context, AdminScreenCaptureService::class.java).apply {
                action = AdminScreenCaptureService.ACTION_STOP_RECORDING
            }
            context.startService(stopIntent)
            return
        }
        launchProjectionConsent(context, MODE_RECORD)
    }

    private fun launchProjectionConsent(context: Context, mode: String) {
        val launcher = projectionLauncher
        if (launcher == null) {
            Toast.makeText(context, "يرجى المحاولة من الشاشة الرئيسية", Toast.LENGTH_SHORT).show()
            return
        }
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mpm == null) {
            Toast.makeText(context, "خدمة التقاط الشاشة غير مدعومة على هذا الجهاز", Toast.LENGTH_SHORT).show()
            return
        }
        pendingMode = mode
        runCatching {
            launcher.invoke(mpm.createScreenCaptureIntent())
        }.onFailure {
            Toast.makeText(context, "تعذر فتح طلب صلاحية التقاط الشاشة", Toast.LENGTH_SHORT).show()
        }
    }

    fun onProjectionPermissionResult(context: Context, resultCode: Int, data: Intent?) {
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            isCapturingScreenshotState.value = false
            Toast.makeText(context, "تم إلغاء إذن التقاط الشاشة", Toast.LENGTH_SHORT).show()
            return
        }
        if (!AppSettingsManager.isCurrentUserAdminOrManager(context)) return

        val serviceIntent = Intent(context, AdminScreenCaptureService::class.java).apply {
            action = if (pendingMode == MODE_RECORD) {
                AdminScreenCaptureService.ACTION_START_RECORDING
            } else {
                AdminScreenCaptureService.ACTION_SCREENSHOT
            }
            putExtra(AdminScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AdminScreenCaptureService.EXTRA_RESULT_DATA, data)
        }
        if (pendingMode == MODE_SCREENSHOT) {
            isCapturingScreenshotState.value = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}
