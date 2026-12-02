package com.almahala.netplay.network

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.UserManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Coordinates silent background notifications (incoming calls + messages) and clean
 * task-removal offline detection without showing any persistent status bar banner.
 */
object MessageNotificationHelper {
    private const val TAG = "MessageNotifHelper"
    private const val CHANNEL_ID = "almahalla_messages_channel_v1"
    private const val PREFS_NOTIF = "almahala_msg_notif_state"

    @Volatile
    var activeOpenChatTargetId: String = ""

    fun cancelLegacyMonitorNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(998801)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                if (nm.getNotificationChannel("almahalla_bg_calls_monitor") != null) {
                    nm.deleteNotificationChannel("almahalla_bg_calls_monitor")
                }
            }
        } catch (_: Throwable) {}
    }

    fun ensureMessageChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "الرسائل الواردة",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "إشعارات الرسائل الجديدة من الأصدقاء"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 220, 120, 220)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), null)
                }
                nm.createNotificationChannel(channel)
            }
        } catch (_: Throwable) {}
    }

    fun recordSelfSentMessageId(context: Context, messageId: String) {
        if (messageId.isBlank()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet("self_msg_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
            existing.add(messageId)
            if (existing.size > 150) {
                val trimmed = existing.toList().takeLast(100).toSet()
                prefs.edit().putStringSet("self_msg_ids", trimmed).apply()
            } else {
                prefs.edit().putStringSet("self_msg_ids", existing).apply()
            }
        } catch (_: Throwable) {}
    }

    fun markConversationReadLocally(context: Context, otherUserId: String, timestamp: Long) {
        if (otherUserId.isBlank()) return
        try {
            val key = "last_notified_at_${otherUserId.trim().lowercase()}"
            val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
            val prev = prefs.getLong(key, 0L)
            if (timestamp > prev) {
                prefs.edit().putLong(key, timestamp).apply()
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(otherUserId.trim().lowercase().hashCode())
        } catch (_: Throwable) {}
    }

    fun checkNewIncomingMessagesAndNotify(context: Context) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return

        val prefs = appCtx.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        val selfIds = prefs.getStringSet("self_msg_ids", emptySet()) ?: emptySet()
        val firstInitKey = "notif_baseline_initialized"
        val isBaselineInit = prefs.getBoolean(firstInitKey, false)

        CloudflareClient.fetchConversationsForNotificationCheck(appCtx) { previews ->
            if (!isBaselineInit) {
                val editor = prefs.edit().putBoolean(firstInitKey, true)
                previews.forEach { p ->
                    val k = "last_notified_at_${p.otherUserId.trim().lowercase()}"
                    editor.putLong(k, p.lastMessageAt)
                    if (p.lastMessageId.isNotBlank()) {
                        editor.putString("last_notified_id_${p.otherUserId.trim().lowercase()}", p.lastMessageId)
                    }
                }
                editor.apply()
                return@fetchConversationsForNotificationCheck
            }

            val myId = CloudflareClient.getCurrentUserId(appCtx)
            val myName = CloudflareClient.getCurrentUsername(appCtx)
            val openChatLower = activeOpenChatTargetId.trim().lowercase()

            for (p in previews) {
                val cleanOther = p.otherUserId.trim().lowercase()
                if (cleanOther.isEmpty()) continue
                if (cleanOther == myId.trim().lowercase() || cleanOther == myName.trim().lowercase()) continue
                if (p.lastMessageAt <= 0L) continue

                val keyTime = "last_notified_at_$cleanOther"
                val keyId = "last_notified_id_$cleanOther"
                val prevAt = prefs.getLong(keyTime, 0L)
                val prevId = prefs.getString(keyId, "") ?: ""

                if (p.lastMessageAt <= prevAt || (p.lastMessageId.isNotBlank() && p.lastMessageId == prevId)) {
                    continue
                }

                // Update stored watermark regardless so we never notify twice for the same message
                prefs.edit()
                    .putLong(keyTime, p.lastMessageAt)
                    .putString(keyId, p.lastMessageId)
                    .apply()

                // Skip if sent by current user
                if (p.lastMessageId.isNotBlank() && selfIds.contains(p.lastMessageId)) continue
                val convId = CloudflareClient.getConversationId(myId, p.otherUserId)
                val localMsgs = CloudflareClient.getLocalChatMessages(appCtx, convId)
                val matchedLocal = localMsgs.firstOrNull {
                    (p.lastMessageId.isNotBlank() && it.id == p.lastMessageId) ||
                        (kotlin.math.abs(it.createdAt - p.lastMessageAt) < 2000L && it.isOutgoing)
                }
                if (matchedLocal != null && matchedLocal.isOutgoing) continue

                // Skip notification banner if user currently has this exact chat open in foreground
                if (DashboardActivity.isInForeground && openChatLower.isNotEmpty() &&
                    (openChatLower == cleanOther || openChatLower == p.otherUsername.trim().lowercase())
                ) {
                    continue
                }

                showMessageNotification(
                    context = appCtx,
                    otherUserId = p.otherUserId,
                    otherUsername = p.otherUsername.ifBlank { p.otherUserId },
                    messagePreview = p.lastMessageText.ifBlank { "رسالة جديدة" }
                )
            }
        }
    }

    private fun showMessageNotification(
        context: Context,
        otherUserId: String,
        otherUsername: String,
        messagePreview: String
    ) {
        try {
            ensureMessageChannel(context)
            val notifId = otherUserId.trim().lowercase().hashCode()
            val openIntent = Intent(context, DashboardActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_chat_id", otherUserId)
                putExtra("open_chat_name", otherUsername)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(otherUsername)
                .setContentText(messagePreview)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setContentIntent(pendingIntent)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(notifId, notification)
        } catch (e: Throwable) {
            Log.w(TAG, "showMessageNotification warning: ${e.message}")
        }
    }
}

/**
 * Silent non-foreground service whose sole purpose is detecting when the user explicitly
 * swipes/closes the app from Recent Apps (onTaskRemoved) so we ONLY mark them offline then,
 * NOT when they simply minimize the app to browse other apps.
 */
class AppTaskMonitorService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val appCtx = applicationContext ?: this
        try {
            HeartbeatManager.stopHeartbeat(appCtx, sendOfflineSignal = true)
            BackgroundSyncScheduler.scheduleWhenClosed(appCtx)
        } catch (_: Throwable) {}
        super.onTaskRemoved(rootIntent)
        stopSelf()
    }

    companion object {
        fun startIfForeground(context: Context) {
            val appCtx = context.applicationContext ?: context
            val hasSession = UserManager.getCurrentUser(appCtx) != null ||
                !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
            if (!hasSession) return
            try {
                appCtx.startService(Intent(appCtx, AppTaskMonitorService::class.java))
            } catch (_: Throwable) {}
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext ?: context
            try {
                appCtx.stopService(Intent(appCtx, AppTaskMonitorService::class.java))
            } catch (_: Throwable) {}
        }
    }
}

/**
 * Zero-UI JobService that polls calls & messages silently in the background even when
 * the app is closed, without keeping any annoying foreground notification in the status bar.
 */
class BackgroundNotificationJobService : JobService() {

    private val jobScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartJob(params: JobParameters?): Boolean {
        val appCtx = applicationContext ?: this
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) {
            jobFinished(params, false)
            return false
        }

        jobScope.launch {
            try {
                CallSignalingManager.pollIncomingCallOnce(appCtx)
                MessageNotificationHelper.checkNewIncomingMessagesAndNotify(appCtx)
            } catch (_: Throwable) {
            } finally {
                BackgroundSyncScheduler.rescheduleJob(appCtx)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return true
    }
}

/**
 * Backup AlarmManager & Boot/Update receiver so closed-app call and message notifications
 * continue working reliably across device Doze, app updates, and reboots.
 */
class BackgroundPollReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                CallSignalingManager.pollIncomingCallOnce(appCtx)
                MessageNotificationHelper.checkNewIncomingMessagesAndNotify(appCtx)
                BackgroundSyncScheduler.ensureScheduled(appCtx)
            } catch (_: Throwable) {
            } finally {
                try { pendingResult.finish() } catch (_: Throwable) {}
            }
        }
    }

    companion object {
        const val ACTION_BACKGROUND_POLL = "com.almahala.netplay.ACTION_BACKGROUND_POLL"
    }
}

object BackgroundSyncScheduler {
    private const val JOB_ID_BG_POLL = 7701
    private const val ALARM_REQ_CODE = 7702

    fun ensureScheduled(context: Context) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return
        rescheduleJob(appCtx)
        scheduleAlarm(appCtx, 25_000L)
    }

    fun scheduleWhenClosed(context: Context) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return
        rescheduleJob(appCtx)
        scheduleAlarm(appCtx, 15_000L)
    }

    fun rescheduleJob(context: Context) {
        try {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val comp = ComponentName(context, BackgroundNotificationJobService::class.java)
            val builder = JobInfo.Builder(JOB_ID_BG_POLL, comp)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(15_000L)
                .setOverrideDeadline(40_000L)
            try {
                builder.setPersisted(true)
            } catch (_: Throwable) {}
            js.schedule(builder.build())
        } catch (_: Throwable) {}
    }

    private fun scheduleAlarm(context: Context, delayMs: Long) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, BackgroundPollReceiver::class.java).apply {
                action = BackgroundPollReceiver.ACTION_BACKGROUND_POLL
            }
            val pi = PendingIntent.getBroadcast(
                context,
                ALARM_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        } catch (_: Throwable) {}
    }

    fun cancelAll(context: Context) {
        try {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            js?.cancel(JOB_ID_BG_POLL)
        } catch (_: Throwable) {}
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            val intent = Intent(context, BackgroundPollReceiver::class.java).apply {
                action = BackgroundPollReceiver.ACTION_BACKGROUND_POLL
            }
            val pi = PendingIntent.getBroadcast(
                context,
                ALARM_REQ_CODE,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) am?.cancel(pi)
        } catch (_: Throwable) {}
    }
}
