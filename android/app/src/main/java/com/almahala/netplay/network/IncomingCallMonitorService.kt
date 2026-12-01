package com.almahala.netplay.network

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.UserManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Sticky foreground service that keeps incoming call signaling alive even when the
 * user minimizes the app or turns the screen off, so incoming calls always ring
 * and wake the device immediately.
 */
class IncomingCallMonitorService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureForegroundNotification()
        startMonitorLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundNotification()
        if (monitorJob?.isActive != true) {
            startMonitorLoop()
        }
        return START_STICKY
    }

    private fun ensureForegroundNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                val existing = nm.getNotificationChannel(CHANNEL_ID)
                if (existing == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "استقبال المكالمات في الخلفية",
                        NotificationManager.IMPORTANCE_MIN
                    ).apply {
                        description = "يبقي التطبيق مستعداً لاستقبال المكالمات الواردة"
                        setShowBadge(false)
                        setSound(null, null)
                        enableVibration(false)
                    }
                    nm.createNotificationChannel(channel)
                }
            }

            val openAppIntent = Intent(this, DashboardActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                this,
                100,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setContentTitle("المحلّة")
                .setContentText("متاح لاستقبال المكالمات")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(openAppPi)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enter foreground: ${t.message}")
        }
    }

    private fun startMonitorLoop() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            val appCtx = applicationContext ?: this@IncomingCallMonitorService
            while (isActive) {
                try {
                    val hasUser = UserManager.getCurrentUser(appCtx) != null ||
                        !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
                    if (hasUser) {
                        CallSignalingManager.pollIncomingCallOnce(appCtx)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Monitor loop error: ${e.message}")
                }
                val delayMs = if (DashboardActivity.isInForeground) 900L else 1400L
                delay(delayMs)
            }
        }
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "IncomingCallService"
        private const val CHANNEL_ID = "almahalla_bg_calls_monitor"
        private const val NOTIFICATION_ID = 998801

        fun start(context: Context) {
            val appCtx = context.applicationContext ?: context
            val hasSession = UserManager.getCurrentUser(appCtx) != null ||
                !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
            if (!hasSession) return
            try {
                val intent = Intent(appCtx, IncomingCallMonitorService::class.java)
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to start foreground monitor: ${t.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext ?: context
            try {
                appCtx.stopService(Intent(appCtx, IncomingCallMonitorService::class.java))
            } catch (_: Throwable) {}
        }
    }
}
