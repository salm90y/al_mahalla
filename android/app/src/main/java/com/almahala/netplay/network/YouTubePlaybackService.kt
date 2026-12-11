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
import com.almahala.netplay.DashboardActivity

/**
 * Lightweight Foreground Service (mediaPlayback) that keeps YouTube Watch-Party
 * playback and audio alive when the app moves to the background or screen locks.
 */
class YouTubePlaybackService : Service() {

    companion object {
        private const val TAG = "YouTubePlaybackService"
        private const val CHANNEL_ID = "almahalla_yt_playback_channel"
        private const val NOTIFICATION_ID = 998833
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_PLAYING = "extra_playing"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startOrUpdate(context: Context, title: String, isPlaying: Boolean) {
            val appCtx = context.applicationContext ?: context
            try {
                val intent = Intent(appCtx, YouTubePlaybackService::class.java).apply {
                    putExtra(EXTRA_TITLE, title.ifBlank { "غرفة مشاهدة يوتيوب" })
                    putExtra(EXTRA_PLAYING, isPlaying)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Unable to start YouTubePlaybackService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext ?: context
            isRunning = false
            try {
                appCtx.stopService(Intent(appCtx, YouTubePlaybackService::class.java))
            } catch (_: Throwable) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE)?.ifBlank { "غرفة مشاهدة يوتيوب" }
            ?: "غرفة مشاهدة يوتيوب"
        val isPlaying = intent?.getBooleanExtra(EXTRA_PLAYING, true) ?: true

        val openAppIntent = Intent(this, DashboardActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusLine = if (isPlaying) "قيد التشغيل في الخلفية" else "متوقف مؤقتاً"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(statusLine)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isRunning = true
        } catch (e: Throwable) {
            Log.w(TAG, "startForeground failed: ${e.message}")
            stopSelf()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "تشغيل غرف المشاهدة",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "يحافظ على استمرار صوت الفيديو عند التصغير أو إطفاء الشاشة"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }
}
