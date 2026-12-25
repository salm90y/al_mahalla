package com.almahala.admin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.almahala.admin.AdminMainActivity
import com.almahala.admin.model.AdminPs1GameItem
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.network.AdminApiClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Foreground upload service for large game files (up to 1 GB+).
 * Keeps CPU & Wi-Fi awake while the Admin app is in the background or screen is off,
 * preventing Android from throttling or cancelling 800 MB+ multipart uploads.
 */
class AdminUploadForegroundService : Service() {

    data class GameUploadJob(
        val id: String = "job_${System.nanoTime()}",
        val title: String,
        val description: String = "",
        val category: String = "كلاسيك",
        val platform: String = "ps1",
        val coverUri: Uri? = null,
        val coverUrlInput: String = "",
        val romUri: Uri? = null,
        val romUrlInput: String = "",
        val isBatchItem: Boolean = false
    )

    data class UploadUiState(
        val isUploading: Boolean = false,
        val currentTitle: String = "",
        val stageLabel: String = "",
        val progressPercent: Int = 0,
        val sentBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val speedBytesPerSec: Long = 0L,
        val etaSeconds: Long = -1L,
        val queueCompleted: Int = 0,
        val queueTotal: Int = 0,
        val queueFailed: Int = 0,
        val isBatch: Boolean = false,
        val lastFinishedSuccess: Boolean? = null,
        val lastFinishedMessage: String = "",
        val lastSavedGame: AdminPs1GameItem? = null,
        val eventSeq: Long = 0L
    )

    companion object {
        private const val CHANNEL_ID = "admin_game_uploads"
        private const val NOTIFICATION_ID = 4401
        private const val ACTION_START_QUEUE = "com.almahala.admin.action.START_UPLOAD_QUEUE"
        private const val ACTION_CANCEL_UPLOAD = "com.almahala.admin.action.CANCEL_UPLOAD"

        private val jobQueue = ConcurrentLinkedQueue<GameUploadJob>()
        private val workerRunning = AtomicBoolean(false)
        private val cancelRequested = AtomicBoolean(false)
        private val completedCount = AtomicInteger(0)
        private val failedCount = AtomicInteger(0)
        private val totalBatchCount = AtomicInteger(0)
        private val eventSeqCounter = AtomicLong(0L)
        private val isBatchSession = AtomicBoolean(false)

        private val _uploadState = MutableStateFlow(UploadUiState())
        val uploadState: StateFlow<UploadUiState> = _uploadState.asStateFlow()

        fun enqueueSingleGame(context: Context, job: GameUploadJob) {
            cancelRequested.set(false)
            if (!workerRunning.get()) {
                completedCount.set(0)
                failedCount.set(0)
                totalBatchCount.set(1)
                isBatchSession.set(false)
            } else {
                totalBatchCount.incrementAndGet()
            }
            jobQueue.add(job)
            _uploadState.value = _uploadState.value.copy(
                isUploading = true,
                currentTitle = _uploadState.value.currentTitle.ifBlank { job.title },
                stageLabel = _uploadState.value.stageLabel.ifBlank { "جاري تجهيز الرفع في الخلفية..." },
                queueTotal = totalBatchCount.get()
            )
            startServiceSafely(context)
        }

        fun enqueueBatchGames(context: Context, jobs: List<GameUploadJob>) {
            if (jobs.isEmpty()) return
            cancelRequested.set(false)
            if (!workerRunning.get()) {
                completedCount.set(0)
                failedCount.set(0)
                totalBatchCount.set(jobs.size)
                isBatchSession.set(true)
            } else {
                totalBatchCount.addAndGet(jobs.size)
                isBatchSession.set(true)
            }
            jobQueue.addAll(jobs)
            _uploadState.value = _uploadState.value.copy(
                isUploading = true,
                currentTitle = _uploadState.value.currentTitle.ifBlank { jobs.first().title },
                stageLabel = "جاري تجهيز رفع ${jobs.size} لعبة في الخلفية...",
                queueTotal = totalBatchCount.get(),
                isBatch = true
            )
            startServiceSafely(context)
        }

        fun requestCancel(context: Context) {
            cancelRequested.set(true)
            jobQueue.clear()
            _uploadState.value = _uploadState.value.copy(
                stageLabel = "جاري إلغاء الرفع بأمان..."
            )
            runCatching {
                val intent = Intent(context.applicationContext, AdminUploadForegroundService::class.java).apply {
                    action = ACTION_CANCEL_UPLOAD
                }
                context.applicationContext.startService(intent)
            }
        }

        fun clearLastFinishedNotice() {
            _uploadState.value = _uploadState.value.copy(
                lastFinishedSuccess = null,
                lastFinishedMessage = ""
            )
        }

        fun formatSpeedAndEta(speedBps: Long, etaSec: Long): String {
            val speedText = if (speedBps > 0L) "${formatByteSize(speedBps)}/ث" else ""
            val etaText = if (etaSec in 0L..86_400L) {
                val mins = etaSec / 60L
                val secs = etaSec % 60L
                if (mins >= 60L) {
                    val hrs = mins / 60L
                    String.format(Locale.US, "%d:%02d:%02d", hrs, mins % 60L, secs)
                } else {
                    String.format(Locale.US, "%02d:%02d", mins, secs)
                }
            } else ""
            return when {
                speedText.isNotEmpty() && etaText.isNotEmpty() -> "$speedText • متبقي $etaText"
                speedText.isNotEmpty() -> speedText
                etaText.isNotEmpty() -> "متبقي $etaText"
                else -> ""
            }
        }

        private fun startServiceSafely(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, AdminUploadForegroundService::class.java).apply {
                action = ACTION_START_QUEUE
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotificationMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_UPLOAD) {
            cancelRequested.set(true)
            jobQueue.clear()
            if (!workerRunning.get()) {
                stopForegroundCleanly()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val initialNotif = buildNotification(
            title = _uploadState.value.currentTitle.ifBlank { "رفع الألعاب السريع" },
            contentText = "جاري تحضير الرفع في الخلفية...",
            percent = 0,
            indeterminate = true,
            ongoing = true
        )
        startForegroundCompat(initialNotif)

        if (workerRunning.compareAndSet(false, true)) {
            acquireLocks()
            thread(name = "almahala_fg_upload_worker", isDaemon = false) {
                processQueueLoop()
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun processQueueLoop() {
        var lastSaved: AdminPs1GameItem? = null
        var lastError = ""
        try {
            while (!cancelRequested.get()) {
                val job = jobQueue.poll() ?: break
                val idxLabel = if (isBatchSession.get() && totalBatchCount.get() > 1) {
                    "(${completedCount.get() + failedCount.get() + 1}/${totalBatchCount.get()}) "
                } else ""

                _uploadState.value = _uploadState.value.copy(
                    isUploading = true,
                    currentTitle = job.title,
                    stageLabel = "${idxLabel}جاري تجهيز الرفع...",
                    progressPercent = 1,
                    sentBytes = 0L,
                    totalBytes = 0L,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    queueCompleted = completedCount.get(),
                    queueTotal = totalBatchCount.get(),
                    queueFailed = failedCount.get(),
                    isBatch = isBatchSession.get()
                )
                updateNotificationThrottled(
                    title = "${idxLabel}رفع: ${job.title}",
                    contentText = "جاري التهيئة للرفع السريع...",
                    percent = 1,
                    indeterminate = true,
                    force = true
                )

                val result = AdminApiClient.publishPs1GameFastBlocking(
                    context = applicationContext,
                    title = job.title,
                    description = job.description,
                    category = job.category,
                    platform = job.platform,
                    coverUri = job.coverUri,
                    coverUrlInput = job.coverUrlInput,
                    romUri = job.romUri,
                    romUrlInput = job.romUrlInput,
                    cancelFlag = cancelRequested,
                    onProgress = { pct, sent, total, stage, speedBps, etaSec ->
                        _uploadState.value = _uploadState.value.copy(
                            isUploading = true,
                            currentTitle = job.title,
                            stageLabel = "$idxLabel$stage",
                            progressPercent = pct,
                            sentBytes = sent,
                            totalBytes = total,
                            speedBytesPerSec = speedBps,
                            etaSeconds = etaSec,
                            queueCompleted = completedCount.get(),
                            queueTotal = totalBatchCount.get(),
                            queueFailed = failedCount.get(),
                            isBatch = isBatchSession.get()
                        )
                        val extra = formatSpeedAndEta(speedBps, etaSec)
                        val sizePart = if (total > 0L) "${formatByteSize(sent)} / ${formatByteSize(total)}" else stage
                        val notifText = if (extra.isNotEmpty()) "$pct% • $sizePart • $extra" else "$pct% • $sizePart"
                        updateNotificationThrottled(
                            title = "${idxLabel}رفع: ${job.title}",
                            contentText = notifText,
                            percent = pct,
                            indeterminate = false,
                            force = pct >= 98
                        )
                    }
                )

                if (result.cancelled || cancelRequested.get()) {
                    lastError = "تم إلغاء الرفع"
                    break
                } else if (result.success) {
                    completedCount.incrementAndGet()
                    lastSaved = result.game ?: lastSaved
                    if (isBatchSession.get()) {
                        _uploadState.value = _uploadState.value.copy(
                            queueCompleted = completedCount.get(),
                            lastSavedGame = result.game,
                            eventSeq = eventSeqCounter.incrementAndGet()
                        )
                    }
                } else {
                    failedCount.incrementAndGet()
                    lastError = result.error.orEmpty().ifBlank { "تعذر رفع اللعبة" }
                }
            }
        } catch (t: Throwable) {
            failedCount.incrementAndGet()
            lastError = t.message ?: t.javaClass.simpleName
        } finally {
            val done = completedCount.get()
            val failed = failedCount.get()
            val wasCancelled = cancelRequested.get()
            val batch = isBatchSession.get()
            cancelRequested.set(false)
            workerRunning.set(false)
            releaseLocks()

            if (batch) {
                runCatching { AdminApiClient.clearBatchTempFiles(applicationContext) }
            }

            val overallSuccess = !wasCancelled && done > 0 && failed == 0
            val finalMsg = when {
                wasCancelled -> "تم إلغاء عملية الرفع"
                batch && failed == 0 && done > 0 -> "تم رفع ونشر $done لعبة بنجاح وتظهر الآن في المتجر!"
                batch && done > 0 -> "تم رفع $done لعبة بنجاح (تعذر رفع $failed)"
                !batch && done > 0 -> "تم حفظ ونشر «${lastSaved?.title ?: _uploadState.value.currentTitle}» بنجاح ويظهر الآن في متجر الألعاب"
                else -> lastError.ifBlank { "فشل رفع اللعبة" }
            }

            _uploadState.value = UploadUiState(
                isUploading = false,
                currentTitle = "",
                stageLabel = "",
                progressPercent = if (overallSuccess) 100 else 0,
                queueCompleted = done,
                queueTotal = totalBatchCount.get(),
                queueFailed = failed,
                isBatch = batch,
                lastFinishedSuccess = !wasCancelled && done > 0,
                lastFinishedMessage = finalMsg,
                lastSavedGame = lastSaved,
                eventSeq = eventSeqCounter.incrementAndGet()
            )

            stopForegroundCleanly()
            showCompletionNotification(
                title = if (overallSuccess) "اكتمل الرفع بنجاح" else if (wasCancelled) "تم إلغاء الرفع" else "تنبيه أثناء الرفع",
                body = finalMsg
            )
            stopSelf()
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun stopForegroundCleanly() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "رفع الألعاب في الخلفية",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "إبقاء رفع الألعاب الكبيرة مستمراً بسرعة كاملة عند وضع التطبيق بالخلفية"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(
        title: String,
        contentText: String,
        percent: Int,
        indeterminate: Boolean,
        ongoing: Boolean
    ): Notification {
        val openIntent = Intent(this, AdminMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPending = PendingIntent.getActivity(this, 10, openIntent, piFlags)

        val cancelIntent = Intent(this, AdminUploadForegroundService::class.java).apply {
            action = ACTION_CANCEL_UPLOAD
        }
        val cancelPending = PendingIntent.getService(this, 11, cancelIntent, piFlags)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openPending)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, percent.coerceIn(0, 100), indeterminate)

        if (ongoing) {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "إلغاء الرفع", cancelPending)
        }
        return builder.build()
    }

    private fun updateNotificationThrottled(
        title: String,
        contentText: String,
        percent: Int,
        indeterminate: Boolean,
        force: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastNotificationMs) < 550L) return
        lastNotificationMs = now
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.notify(NOTIFICATION_ID, buildNotification(title, contentText, percent, indeterminate, ongoing = true))
        }
    }

    private fun showCompletionNotification(title: String, body: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(this, AdminMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            12,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID + 1, notif) }
    }

    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlMahalaAdmin:GameUploadWakeLock").apply {
                    setReferenceCounted(false)
                    acquire(3 * 60 * 60 * 1000L) // 3 hours max safety cap
                }
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null && wifiLock == null) {
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "AlMahalaAdmin:GameUploadWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }
}
