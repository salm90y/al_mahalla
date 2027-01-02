package com.almahala.netplay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.netplay.network.AdminScreenCaptureManager
import com.almahala.netplay.network.AppTaskMonitorService
import com.almahala.netplay.network.BackgroundSyncScheduler
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.GlobalV2RayManager
import com.almahala.netplay.network.HeartbeatManager
import com.almahala.netplay.network.MessageNotificationHelper
import com.almahala.netplay.ui.compose.NetPlayTheme
import com.almahala.netplay.ui.compose.RootAppShell

class DashboardActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var isInForeground: Boolean = false

        var pendingOpenChat by mutableStateOf<Pair<String, String>?>(null)
    }

    private val requestAllPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // All permissions processed
    }

    private val adminMediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        AdminScreenCaptureManager.onProjectionPermissionResult(this, result.resultCode, result.data)
    }

    private fun consumeNotificationIntent(intent: Intent?) {
        val chatId = intent?.getStringExtra("open_chat_id")?.trim().orEmpty()
        if (chatId.isNotEmpty()) {
            val chatName = intent?.getStringExtra("open_chat_name")?.trim().orEmpty().ifBlank { chatId }
            pendingOpenChat = Pair(chatId, chatName)
            intent?.removeExtra("open_chat_id")
            intent?.removeExtra("open_chat_name")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Ensure notifications are enabled by default, ensure channels, cancel legacy banner
        AdminScreenCaptureManager.attachProjectionLauncher { projectionIntent ->
            adminMediaProjectionLauncher.launch(projectionIntent)
        }
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))
        AppSettingsManager.ensureNotificationsDefaultEnabled(this)
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        MessageNotificationHelper.ensureMessageChannel(this)
        CallSignalingManager.createCallNotificationChannel(this)
        HeartbeatManager.setAppTaskAlive(this, true)
        AppTaskMonitorService.startIfForeground(this)
        BackgroundSyncScheduler.ensureScheduled(this)
        GlobalV2RayManager.init(this)

        consumeNotificationIntent(intent)

        // 2. Request notification permission on launch (Android 13+)
        checkAndRequestAllPermissions()

        // 3. Keep real-time presence heartbeat running while app is open or minimized
        HeartbeatManager.startHeartbeat(this)

        // Ensure status bar and navigation bar seamlessly blend with the light theme
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = true
        insetsController.isAppearanceLightNavigationBars = true
        insetsController.show(WindowInsetsCompat.Type.statusBars())

        setContent {
            NetPlayTheme(darkTheme = false) {
                RootAppShell()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationIntent(intent)
    }

    private fun checkAndRequestAllPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestAllPermissionsLauncher.launch(permissionsToRequest.toTypedArray())
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            AppSettingsManager.isNotificationsEnabled(this)
        ) {
            try {
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                }
                startActivity(intent)
            } catch (_: Throwable) {}
        }
    }

    override fun onStart() {
        super.onStart()
        MessageNotificationHelper.cancelLegacyMonitorNotification(this)
        HeartbeatManager.setAppTaskAlive(this, true)
        HeartbeatManager.startHeartbeat(this)
        AppTaskMonitorService.startIfForeground(this)
        BackgroundSyncScheduler.ensureScheduled(this)
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        AppSettingsManager.markActivityResumed(this)
        CallSignalingManager.pollIncomingCallOnce(this)
        MessageNotificationHelper.checkNewIncomingMessagesAndNotify(this)
        AutoGeoLocationManager.startLiveLocationTracking(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))
        }
    }

    override fun onPause() {
        isInForeground = false
        AutoGeoLocationManager.stopLiveLocationTracking(this)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        isInForeground = false
        // Do NOT stop HeartbeatManager or mark offline here:
        // User remains ONLINE while browsing other apps until app is actually closed.
    }

    override fun onDestroy() {
        AdminScreenCaptureManager.attachProjectionLauncher(null)
        super.onDestroy()
        isInForeground = false
    }
}
