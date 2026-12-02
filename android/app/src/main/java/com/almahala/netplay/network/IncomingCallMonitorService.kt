package com.almahala.netplay.network

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.UserManager

/**
 * Legacy compatibility facade.
 * IMPORTANT: Never posts an ongoing foreground notification ("متاح لاستقبال المكالمات") in the top bar.
 * Delegates silently to in-process polling, AppTaskMonitorService, and BackgroundSyncScheduler.
 */
class IncomingCallMonitorService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context) {
            val appCtx = context.applicationContext ?: context
            MessageNotificationHelper.cancelLegacyMonitorNotification(appCtx)
            val hasSession = UserManager.getCurrentUser(appCtx) != null ||
                !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
            if (!hasSession) return
            BackgroundSyncScheduler.ensureScheduled(appCtx)
            if (DashboardActivity.isInForeground) {
                AppTaskMonitorService.startIfForeground(appCtx)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext ?: context
            MessageNotificationHelper.cancelLegacyMonitorNotification(appCtx)
            AppTaskMonitorService.stop(appCtx)
            BackgroundSyncScheduler.cancelAll(appCtx)
            try {
                appCtx.stopService(Intent(appCtx, IncomingCallMonitorService::class.java))
            } catch (_: Throwable) {}
        }
    }
}
