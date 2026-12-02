package com.almahala.admin.ui.compose

import android.app.Activity
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import com.almahala.admin.R

val TajawalFontFamily = FontFamily(
    Font(R.font.tajawal_light, FontWeight.Light),
    Font(R.font.tajawal_regular, FontWeight.Normal),
    Font(R.font.tajawal_medium, FontWeight.Medium),
    Font(R.font.tajawal_bold, FontWeight.Bold),
    Font(R.font.tajawal_extrabold, FontWeight.ExtraBold),
    Font(R.font.tajawal_black, FontWeight.Black)
)

val AdminBlue = Color(0xFF2563EB)
val AdminBlueDark = Color(0xFF1D4ED8)
val AdminNavy = Color(0xFF0F172A)
val AdminSlate = Color(0xFF64748B)
val AdminBgLight = Color(0xFFF0F6FF)
val AdminCardLight = Color(0xFFFFFFFF)
val AdminBorderLight = Color(0xFFE2E8F0)

val AdminBgDark = Color(0xFF0F172A)
val AdminCardDark = Color(0xFF1E293B)
val AdminBorderDark = Color(0xFF334155)

val StatusEmerald = Color(0xFF10B981)
val StatusRose = Color(0xFFDC2626)
val StatusAmber = Color(0xFFD97706)
val StatusIndigo = Color(0xFF4F46E5)

@Composable
fun AlMahalaAdminTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = AdminBlue,
            background = AdminBgDark,
            surface = AdminCardDark,
            onPrimary = Color.White,
            onBackground = Color(0xFFF8FAFC),
            onSurface = Color(0xFFF8FAFC)
        )
    } else {
        lightColorScheme(
            primary = AdminBlue,
            background = AdminBgLight,
            surface = AdminCardLight,
            onPrimary = Color.White,
            onBackground = AdminNavy,
            onSurface = AdminNavy
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
