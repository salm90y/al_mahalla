package com.almahala.netplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.netplay.ui.compose.AppUpdateScreen
import com.almahala.netplay.ui.compose.NetPlayTheme

class AppUpdateActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettingsManager.registerActivity(this)
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.isScreenshotBlock(this))

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = true
        insetsController.isAppearanceLightNavigationBars = true
        insetsController.show(WindowInsetsCompat.Type.statusBars())

        setContent {
            NetPlayTheme(darkTheme = false) {
                AppUpdateScreen(
                    onNavigateBack = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.isScreenshotBlock(this))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.isScreenshotBlock(this))
        }
    }

    override fun onDestroy() {
        AppSettingsManager.unregisterActivity(this)
        super.onDestroy()
    }
}
