
package com.almahala.netplay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.HeartbeatManager
import com.almahala.netplay.network.IncomingCallMonitorService
import com.almahala.netplay.ui.compose.NetPlayTheme
import com.almahala.netplay.ui.compose.RootAppShell

class DashboardActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var isInForeground: Boolean = false
    }

    private val requestAllPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // All permissions processed
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Initialize notification channels & sticky incoming-call monitor immediately
        CallSignalingManager.createCallNotificationChannel(this)
        IncomingCallMonitorService.start(this)

        // 2. Request all required app permissions & notifications on install/launch
        checkAndRequestAllPermissions()

        // 3. Start real-time presence heartbeat
        HeartbeatManager.startHeartbeat(this)

        // Ensure status bar and navigation bar seamlessly blend with the light theme
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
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

    private fun checkAndRequestAllPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        // Only request notifications on launch (Android 13+) so user receives incoming calls & messages
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Camera, Microphone, and Location are strictly requested on-demand when user initiates calls or media
        if (permissionsToRequest.isNotEmpty()) {
            requestAllPermissionsLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    override fun onStart() {
        super.onStart()
        HeartbeatManager.startHeartbeat(this)
        IncomingCallMonitorService.start(this)
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        CallSignalingManager.pollIncomingCallOnce(this)
    }

    override fun onPause() {
        isInForeground = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        isInForeground = false
        if (!CallActivity.isCallActive) {
            HeartbeatManager.stopHeartbeat(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isInForeground = false
        if (!CallActivity.isCallActive) {
            HeartbeatManager.stopHeartbeat(this)
        }
    }
}
