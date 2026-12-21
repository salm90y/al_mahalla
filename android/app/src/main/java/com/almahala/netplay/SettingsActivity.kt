package com.almahala.netplay

import android.graphics.Color
import android.widget.*
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.netplay.ui.compose.NetPlayTheme
import com.almahala.netplay.ui.compose.WhatsAppSettingsScreen

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))
        // Ensure status bar is visible, transparent, and icons are light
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
                WhatsAppSettingsScreen(
                    onNavigateBack = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppSettingsManager.markActivityResumed(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.shouldBlockCurrentScreen(this, this))
        }
    }
}