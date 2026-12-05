package com.almahala.netplay

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.almahala.netplay.network.AppTaskMonitorService
import com.almahala.netplay.network.BackgroundSyncScheduler
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.HeartbeatManager
import com.almahala.netplay.network.MessageNotificationHelper

/**
 * Process-level lifecycle manager:
 * - Cancels any legacy persistent foreground-service notification on startup.
 * - Keeps user status ONLINE while app runs in foreground or minimized behind other apps.
 * - Schedules silent background call + message notification polling.
 */
class AlMahalaApp : Application() {

    private var startedActivitiesCount = 0

    override fun onCreate() {
        super.onCreate()
        AppSettingsManager.initIfNeeded(this)
        AppSettingsManager.ensureNotificationsDefaultEnabled(this)
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        MessageNotificationHelper.ensureMessageChannel(this)
        CallSignalingManager.createCallNotificationChannel(this)

        val hasSession = UserManager.getCurrentUser(this) != null ||
            !CloudflareClient.getAuthToken(this).isNullOrEmpty()
        if (hasSession) {
            if (HeartbeatManager.isAppTaskAlive(this)) {
                HeartbeatManager.startHeartbeat(this)
            }
            CallSignalingManager.startGlobalIncomingCallWatcher(this)
            BackgroundSyncScheduler.ensureScheduled(this)
        }

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                AppSettingsManager.registerActivity(activity)
                MessageNotificationHelper.cancelLegacyMonitorNotification(activity)
            }

            override fun onActivityStarted(activity: Activity) {
                AppSettingsManager.registerActivity(activity)
                startedActivitiesCount++
                val hasAuth = UserManager.getCurrentUser(activity) != null ||
                    !CloudflareClient.getAuthToken(activity).isNullOrEmpty()
                if (hasAuth) {
                    HeartbeatManager.startHeartbeat(activity)
                    CallSignalingManager.startGlobalIncomingCallWatcher(activity)
                    AppTaskMonitorService.startIfForeground(activity)
                    BackgroundSyncScheduler.ensureScheduled(activity)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                AppSettingsManager.applyScreenshotBlock(activity, AppSettingsManager.isScreenshotBlock(activity))
            }
            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                startedActivitiesCount = (startedActivitiesCount - 1).coerceAtLeast(0)
                // Do NOT mark offline onStop; user may just be browsing other apps.
                // Offline is sent only in AppTaskMonitorService.onTaskRemoved() or on logout.
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {
                AppSettingsManager.unregisterActivity(activity)
            }
        })
    }
}
