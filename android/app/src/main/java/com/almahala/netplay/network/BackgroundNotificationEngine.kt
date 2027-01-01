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
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.DashboardActivity
import com.almahala.netplay.UserManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates background notifications (incoming calls + messages + media/files) and clean
 * task-removal offline detection without showing any persistent status bar banner.
 */
object MessageNotificationHelper {
    private const val TAG = "MessageNotifHelper"
    private const val CHANNEL_ID = "almahalla_messages_channel_v2"
    private const val CHANNEL_SILENT_ID = "almahalla_messages_silent_v2"
    private const val PREFS_NOTIF = "almahala_msg_notif_state"
    private val isCheckingMessages = AtomicBoolean(false)
    @Volatile
    private var lastMessageCheckStartMs: Long = 0L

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
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "الرسائل والملفات الواردة",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "إشعارات الرسائل والصور والملفات الواردة"
                    enableVibration(true)
                    enableLights(true)
                    vibrationPattern = longArrayOf(0, 220, 120, 220)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), audioAttrs)
                }
                nm.createNotificationChannel(channel)
            }
            if (nm.getNotificationChannel(CHANNEL_SILENT_ID) == null) {
                val silentChannel = NotificationChannel(
                    CHANNEL_SILENT_ID,
                    "الإشعارات الصامتة",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "إشعارات صامتة بدون صوت أو اهتزاز"
                    enableVibration(false)
                    setSound(null, null)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(silentChannel)
            }
        } catch (_: Throwable) {}
    }

    fun recordSelfSentMessageId(context: Context, messageId: String) {
        if (messageId.isBlank()) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet("self_msg_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
            existing.add(messageId)
            if (existing.size > 200) {
                val trimmed = existing.toList().takeLast(140).toSet()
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

    private fun formatNotificationPreview(rawText: String, showPreview: Boolean): Pair<String, Boolean> {
        val trimmed = rawText.trim()
        val isCallSignal = trimmed == "[audio_call]" || trimmed == "[video_call]" ||
            trimmed == "[call]" || trimmed == "[call_init]" ||
            trimmed.startsWith("مكالمة صوتية واردة") || trimmed.startsWith("مكالمة فيديو واردة")
        if (isCallSignal) {
            return Pair("📞 مكالمة واردة", true)
        }
        if (!showPreview) {
            return Pair("لديك رسالة جديدة", false)
        }
        val formatted = when {
            trimmed == "[image]" || trimmed == "صورة" -> "📷 أرسل لك صورة"
            trimmed == "[audio]" || trimmed == "رسالة صوتية" -> "🎤 أرسل لك رسالة صوتية"
            trimmed == "[video]" -> "🎬 أرسل لك مقطع فيديو"
            trimmed == "[file]" || trimmed == "ملف" -> "📎 أرسل لك ملفاً مرفقاً"
            trimmed.startsWith("ENC::") -> "💬 رسالة جديدة"
            trimmed.isBlank() -> "💬 رسالة جديدة"
            else -> trimmed
        }
        return Pair(formatted, false)
    }

    fun checkNewIncomingMessagesAndNotify(context: Context) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return
        if (!AppSettingsManager.isNotificationsEnabled(appCtx)) return

        val nowMs = System.currentTimeMillis()
        if (isCheckingMessages.get() && (nowMs - lastMessageCheckStartMs > 12_000L)) {
            isCheckingMessages.set(false)
        }
        if (!isCheckingMessages.compareAndSet(false, true)) return
        lastMessageCheckStartMs = nowMs

        val prefs = appCtx.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        val selfIds = prefs.getStringSet("self_msg_ids", emptySet()) ?: emptySet()
        val notifiedIds = prefs.getStringSet("notified_msg_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val firstInitKey = "notif_baseline_initialized_v2"
        val isBaselineInit = prefs.getBoolean(firstInitKey, false)

        try {
            CloudflareClient.fetchConversationsForNotificationCheck(appCtx) { previews ->
                isCheckingMessages.set(false)
                try {
                    val estNow = CloudflareClient.estimatedServerNowMs()
                    if (!isBaselineInit) {
                        val editor = prefs.edit().putBoolean(firstInitKey, true)
                        for (p in previews) {
                            val cleanOther = p.otherUserId.trim().lowercase()
                            if (cleanOther.isEmpty()) continue
                            val isRecent = p.lastMessageAt > 0L && (estNow - p.lastMessageAt) <= 90_000L
                            if (!isRecent) {
                                editor.putLong("last_notified_at_$cleanOther", p.lastMessageAt)
                                if (p.lastMessageId.isNotBlank()) {
                                    editor.putString("last_notified_id_$cleanOther", p.lastMessageId)
                                    notifiedIds.add(p.lastMessageId)
                                }
                            }
                        }
                        editor.putStringSet("notified_msg_ids", notifiedIds.toList().takeLast(250).toSet())
                        editor.apply()
                    }

                    val myId = CloudflareClient.getCurrentUserId(appCtx)
                    val myName = CloudflareClient.getCurrentUsername(appCtx)
                    val openChatLower = activeOpenChatTargetId.trim().lowercase()
                    val showPreview = AppSettingsManager.isMessagePreview(appCtx)
                    val updatedNotifiedIds = prefs.getStringSet("notified_msg_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
                    var idsChanged = false

                    for (p in previews) {
                        val cleanOther = p.otherUserId.trim().lowercase()
                        if (cleanOther.isEmpty()) continue
                        if (cleanOther == myId.trim().lowercase() || cleanOther == myName.trim().lowercase()) continue
                        if (p.lastMessageAt <= 0L) continue

                        val keyTime = "last_notified_at_$cleanOther"
                        val keyId = "last_notified_id_$cleanOther"
                        val prevAt = prefs.getLong(keyTime, 0L)
                        val prevId = prefs.getString(keyId, "") ?: ""

                        val isAlreadyNotified = if (p.lastMessageId.isNotBlank()) {
                            updatedNotifiedIds.contains(p.lastMessageId) || p.lastMessageId == prevId
                        } else {
                            p.lastMessageAt <= prevAt
                        }
                        if (isAlreadyNotified) continue

                        // Update stored watermark regardless so we never notify twice for the same message
                        prefs.edit()
                            .putLong(keyTime, maxOf(prevAt, p.lastMessageAt))
                            .putString(keyId, p.lastMessageId)
                            .apply()
                        if (p.lastMessageId.isNotBlank()) {
                            updatedNotifiedIds.add(p.lastMessageId)
                            idsChanged = true
                        }

                        // Skip if sent by current user
                        if (p.lastMessageId.isNotBlank() && selfIds.contains(p.lastMessageId)) continue
                        val convId = CloudflareClient.getConversationId(myId, p.otherUserId)
                        val localMsgs = CloudflareClient.getLocalChatMessages(appCtx, convId)
                        val matchedLocal = localMsgs.firstOrNull {
                            (p.lastMessageId.isNotBlank() && it.id == p.lastMessageId) ||
                                (kotlin.math.abs(it.createdAt - p.lastMessageAt) < 2000L && it.isOutgoing)
                        }
                        if (matchedLocal != null && matchedLocal.isOutgoing) continue

                        val (formattedPreview, isCallSignal) = formatNotificationPreview(p.lastMessageText, showPreview)
                        if (isCallSignal) {
                            CallSignalingManager.pollIncomingCallOnce(appCtx)
                            continue
                        }

                        // Skip notification banner ONLY if user currently has this exact chat open in foreground
                        if (DashboardActivity.isInForeground && openChatLower.isNotEmpty() &&
                            (openChatLower == cleanOther || openChatLower == p.otherUsername.trim().lowercase())
                        ) {
                            continue
                        }

                        showMessageNotification(
                            context = appCtx,
                            otherUserId = p.otherUserId,
                            otherUsername = CloudflareClient.pickBestHumanName(
                                p.otherUsername,
                                CloudflareClient.getCachedUserDisplayName(appCtx, p.otherUserId, p.otherUsername)
                            ),
                            messagePreview = formattedPreview
                        )
                    }

                    if (idsChanged) {
                        prefs.edit()
                            .putStringSet("notified_msg_ids", updatedNotifiedIds.toList().takeLast(250).toSet())
                            .apply()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "checkNewIncomingMessages processing error: ${e.message}")
                }
            }
        } catch (e: Throwable) {
            isCheckingMessages.set(false)
            Log.w(TAG, "checkNewIncomingMessages error: ${e.message}")
        }
    }

    private fun showMessageNotification(
        context: Context,
        otherUserId: String,
        otherUsername: String,
        messagePreview: String
    ) {
        try {
            if (!AppSettingsManager.isNotificationsEnabled(context)) return
            ensureMessageChannel(context)

            val mutedChatIds = try {
                context.getSharedPreferences("chat_list_prefs", Context.MODE_PRIVATE)
                    .getStringSet("muted_chat_ids", emptySet()) ?: emptySet()
            } catch (_: Throwable) { emptySet() }
            val isPeerMuted = mutedChatIds.any { it.equals(otherUserId, ignoreCase = true) }
            val playSound = AppSettingsManager.shouldPlayMessageSound(context) && !isPeerMuted

            val activeChannel = if (playSound) CHANNEL_ID else CHANNEL_SILENT_ID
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

            val builder = NotificationCompat.Builder(context, activeChannel)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(otherUsername)
                .setContentText(messagePreview)
                .setStyle(NotificationCompat.BigTextStyle().bigText(messagePreview))
                .setPriority(if (playSound) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setContentIntent(pendingIntent)

            if (playSound) {
                val vibPattern = AppSettingsManager.getMessageVibrate(context)
                when (vibPattern) {
                    "إيقاف", "off" -> {
                        builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_LIGHTS)
                        builder.setVibrate(longArrayOf(0L))
                    }
                    "قصير", "short" -> {
                        builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_LIGHTS)
                        builder.setVibrate(longArrayOf(0L, 140L))
                    }
                    "طويل", "long" -> {
                        builder.setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_LIGHTS)
                        builder.setVibrate(longArrayOf(0L, 450L, 120L, 350L))
                    }
                    else -> builder.setDefaults(NotificationCompat.DEFAULT_ALL)
                }
            } else {
                builder.setSilent(true)
            }

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(notifId, builder.build())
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
        HeartbeatManager.setAppTaskAlive(this, true)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val appCtx = applicationContext ?: this
        try {
            HeartbeatManager.setAppTaskAlive(appCtx, false)
            HeartbeatManager.stopHeartbeat(appCtx, sendOfflineSignal = false)
            val offlineThread = Thread {
                CloudflareClient.sendOfflineSync(appCtx)
            }
            offlineThread.start()
            offlineThread.join(1400L)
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
                HeartbeatManager.setAppTaskAlive(appCtx, true)
                appCtx.startService(Intent(appCtx, AppTaskMonitorService::class.java))
            } catch (_: Throwable) {}
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext ?: context
            try {
                HeartbeatManager.setAppTaskAlive(appCtx, false)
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
                if (HeartbeatManager.isAppTaskAlive(appCtx) && !AppSettingsManager.isHideOnline(appCtx)) {
                    CloudflareClient.sendHeartbeat(appCtx)
                }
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
                if (HeartbeatManager.isAppTaskAlive(appCtx) && !AppSettingsManager.isHideOnline(appCtx)) {
                    CloudflareClient.sendHeartbeat(appCtx)
                }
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
        scheduleAlarm(appCtx, 90_000L)
    }

    fun scheduleWhenClosed(context: Context) {
        val appCtx = context.applicationContext ?: context
        val hasSession = UserManager.getCurrentUser(appCtx) != null ||
            !CloudflareClient.getAuthToken(appCtx).isNullOrEmpty()
        if (!hasSession) return
        rescheduleJob(appCtx)
        scheduleAlarm(appCtx, 90_000L)
    }

    fun rescheduleJob(context: Context) {
        try {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val comp = ComponentName(context, BackgroundNotificationJobService::class.java)
            val builder = JobInfo.Builder(JOB_ID_BG_POLL, comp)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(120_000L)
                .setOverrideDeadline(240_000L)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        } catch (_: SecurityException) {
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, pi)
                }
            } catch (_: Throwable) {}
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
