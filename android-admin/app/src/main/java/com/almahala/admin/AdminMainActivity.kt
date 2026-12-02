package com.almahala.admin

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.almahala.admin.network.AdminApiClient
import com.almahala.admin.ui.compose.AdminDashboardRoot
import com.almahala.admin.ui.compose.AlMahalaAdminTheme

class AdminMainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentManager = AdminApiClient.getCachedAdminUser(this)
        if (currentManager == null || !currentManager.email.equals(AdminApiClient.ALLOWED_MANAGER_EMAIL, ignoreCase = true)) {
            AdminApiClient.logout(this)
            startActivity(Intent(this, AdminAuthActivity::class.java))
            finish()
            return
        }

        // Re-verify manager session against server in background
        AdminApiClient.verifyStoredSession(this) { ok, _ ->
            if (!ok) {
                Toast.makeText(this, "انتهت صلاحية جلسة المدير، يرجى تسجيل الدخول مجدداً", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, AdminAuthActivity::class.java))
                finish()
            }
        }

        val themePrefs = getSharedPreferences("almahala_admin_theme", Context.MODE_PRIVATE)
        val initialDark = themePrefs.getBoolean("dark_mode", false)

        setContent {
            var isDark by remember { mutableStateOf(initialDark) }
            AlMahalaAdminTheme(darkTheme = isDark) {
                AdminDashboardRoot(
                    currentManager = currentManager,
                    isDark = isDark,
                    onToggleTheme = { enabled ->
                        isDark = enabled
                        themePrefs.edit().putBoolean("dark_mode", enabled).apply()
                    },
                    onSignOut = {
                        AdminApiClient.logout(this)
                        startActivity(Intent(this, AdminAuthActivity::class.java))
                        finish()
                    }
                )
            }
        }
    }
}
