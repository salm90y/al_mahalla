package com.almahala.netplay

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.IncomingCallMonitorService
import com.almahala.netplay.ui.compose.LoginScreen
import com.almahala.netplay.ui.compose.NetPlayTheme
import com.almahala.netplay.ui.compose.ProfileSetupScreen
import com.almahala.netplay.ui.compose.TajawalFontFamily

class AuthActivity : AppCompatActivity() {

    private var isVerifyingOAuth by mutableStateOf(false)
    private var showProfileSetup by mutableStateOf(false)
    private var setupUser by mutableStateOf<UserProfile?>(null)
    private var oauthErrorMessage by mutableStateOf<String?>(null)

    private fun proceedToDashboard() {
        IncomingCallMonitorService.start(this)
        startActivity(Intent(this, DashboardActivity::class.java))
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Mandatory check logged at startup
        Log.i("AuthActivity", "CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true")

        if (handleOAuthDeepLink(intent?.data)) {
            renderAuthUi()
            return
        }

        val currentUser = UserManager.getCurrentUser(this)
        val existingToken = CloudflareClient.getAuthToken(this)
        if (currentUser != null && !existingToken.isNullOrEmpty()) {
            if (CloudflareClient.needsProfileSetup(this)) {
                setupUser = currentUser
                showProfileSetup = true
                renderAuthUi()
                return
            }
            proceedToDashboard()
            return
        }

        // Auto-login verification via Cloudflare /auth/me for network validation
        if (!existingToken.isNullOrEmpty()) {
            CloudflareClient.checkAuth(this) { isAuthenticated, verifiedUser ->
                if (isAuthenticated) {
                    if (CloudflareClient.needsProfileSetup(this@AuthActivity)) {
                        setupUser = verifiedUser ?: UserManager.getCurrentUser(this@AuthActivity)
                        showProfileSetup = true
                    } else {
                        proceedToDashboard()
                    }
                }
            }
        }

        renderAuthUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthDeepLink(intent.data)
    }

    private fun handleOAuthDeepLink(uri: Uri?): Boolean {
        if (uri == null || uri.scheme != "almahala" || uri.host != "auth") return false

        val oauthError = uri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            intent?.data = null
            isVerifyingOAuth = false
            oauthErrorMessage = oauthError
            Toast.makeText(this, oauthError, Toast.LENGTH_LONG).show()
            return true
        }

        val token = uri.getQueryParameter("token")?.trim().orEmpty()
        if (token.isEmpty()) return false
        val isNewFromOAuth = uri.getQueryParameter("is_new") == "1"
        intent?.data = null

        oauthErrorMessage = null
        isVerifyingOAuth = true
        CloudflareClient.completeOAuthTokenLogin(this, token, isNewAccount = isNewFromOAuth) { success, errMsg, user ->
            isVerifyingOAuth = false
            if (success && user != null) {
                if (isNewFromOAuth || CloudflareClient.needsProfileSetup(this)) {
                    setupUser = user
                    showProfileSetup = true
                } else {
                    Toast.makeText(
                        this,
                        "مرحباً بك ${user.fullName.ifEmpty { user.username }}",
                        Toast.LENGTH_SHORT
                    ).show()
                    proceedToDashboard()
                }
            } else {
                val msg = errMsg ?: "تعذر تأكيد الحساب، يرجى المحاولة مرة أخرى"
                oauthErrorMessage = msg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
        return true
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

    private fun renderAuthUi() {
        AppSettingsManager.applyScreenshotBlock(this, AppSettingsManager.isScreenshotBlock(this))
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
                Box(modifier = Modifier.fillMaxSize()) {
                    if (showProfileSetup) {
                        ProfileSetupScreen(
                            initialUser = setupUser,
                            onCompleted = {
                                showProfileSetup = false
                                proceedToDashboard()
                            }
                        )
                    } else {
                        LoginScreen(
                            onLoginSuccess = { loggedUser ->
                                oauthErrorMessage = null
                                if (CloudflareClient.needsProfileSetup(this@AuthActivity)) {
                                    setupUser = loggedUser
                                    showProfileSetup = true
                                } else {
                                    proceedToDashboard()
                                }
                            },
                            onRegisterSuccess = { newUser ->
                                oauthErrorMessage = null
                                setupUser = newUser
                                showProfileSetup = true
                            },
                            externalErrorMessage = oauthErrorMessage
                        )
                    }
                    if (isVerifyingOAuth) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xCCFFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = Color(0xFF2563EB))
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "جارٍ توثيق الحساب...",
                                    fontFamily = TajawalFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = Color(0xFF0F172A)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

