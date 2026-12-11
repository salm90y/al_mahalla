package com.almahala.admin

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.admin.network.AdminApiClient
import com.almahala.admin.ui.compose.AdminLoginScreen
import com.almahala.admin.ui.compose.AlMahalaAdminTheme

class AdminAuthActivity : AppCompatActivity() {

    private var isVerifying by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (handleOAuthDeepLink(intent?.data)) {
            renderUi()
            return
        }

        val cachedUser = AdminApiClient.getCachedAdminUser(this)
        val existingToken = AdminApiClient.getAuthToken(this)
        if (cachedUser != null && !existingToken.isNullOrBlank()) {
            openMainConsole()
            return
        }

        if (!existingToken.isNullOrBlank()) {
            isVerifying = true
            AdminApiClient.verifyStoredSession(this) { ok, _ ->
                isVerifying = false
                if (ok) {
                    openMainConsole()
                }
            }
        }

        renderUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthDeepLink(intent.data)
    }

    private fun handleOAuthDeepLink(uri: Uri?): Boolean {
        if (uri == null || uri.scheme != "almahala-admin" || uri.host != "auth") return false

        val oauthError = uri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            intent?.data = null
            isVerifying = false
            errorMessage = oauthError
            Toast.makeText(this, oauthError, Toast.LENGTH_LONG).show()
            return true
        }

        val token = uri.getQueryParameter("token")?.trim().orEmpty()
        if (token.isEmpty()) return false
        intent?.data = null

        isVerifying = true
        errorMessage = null
        AdminApiClient.completeOAuthTokenLogin(this, token) { success, errMsg, user ->
            isVerifying = false
            if (success && user != null) {
                Toast.makeText(
                    this,
                    "تم التحقق من المدير: ${user.displayName}",
                    Toast.LENGTH_SHORT
                ).show()
                openMainConsole()
            } else {
                val msg = errMsg ?: "تعذر التحقق من صلاحية المدير"
                errorMessage = msg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
        return true
    }

    private fun openMainConsole() {
        startActivity(Intent(this, AdminMainActivity::class.java))
        finish()
    }

    private fun renderUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        insetsController.show(WindowInsetsCompat.Type.statusBars())

        setContent {
            AlMahalaAdminTheme(darkTheme = true) {
                AdminLoginScreen(
                    isLoading = isVerifying,
                    errorMessage = errorMessage,
                    onGoogleSignInClick = {
                        errorMessage = null
                        try {
                            val url = AdminApiClient.getGoogleOAuthStartUrl(this)
                            val uri = Uri.parse(url)
                            val probeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://accounts.google.com")).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                            }
                            val defaultPkg = runCatching {
                                packageManager.resolveActivity(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                            }.getOrNull()?.takeIf {
                                it.isNotBlank() &&
                                    it != "android" &&
                                    it != packageName &&
                                    !it.contains("googlequicksearchbox", ignoreCase = true) &&
                                    !it.contains("resolver", ignoreCase = true) &&
                                    !it.contains("chooser", ignoreCase = true)
                            }
                            val preferredPkg = defaultPkg ?: runCatching {
                                val candidates = packageManager.queryIntentActivities(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                                    .mapNotNull { it.activityInfo?.packageName }
                                    .filter { it.isNotBlank() && it != packageName && it != "android" }
                                listOf(
                                    "com.android.chrome",
                                    "com.chrome.beta",
                                    "com.sec.android.app.sbrowser",
                                    "org.mozilla.firefox",
                                    "com.microsoft.emmx"
                                ).firstOrNull { it in candidates } ?: candidates.firstOrNull()
                            }.getOrNull()

                            val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                if (!preferredPkg.isNullOrBlank()) {
                                    setPackage(preferredPkg)
                                }
                            }
                            try {
                                startActivity(browserIntent)
                            } catch (_: Exception) {
                                startActivity(
                                    Intent(Intent.ACTION_VIEW, uri).apply {
                                        addCategory(Intent.CATEGORY_BROWSABLE)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            }
                        } catch (_: Exception) {
                            Toast.makeText(this, "تعذر فتح المتصفح لتسجيل الدخول", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }
}
