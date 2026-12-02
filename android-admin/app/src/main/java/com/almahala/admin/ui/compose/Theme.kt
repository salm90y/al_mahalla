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

// Dedicated Operations & Administration Palette (Obsidian + Emerald + Gold)
val ConsoleBgDark = Color(0xFF090D16)
val ConsolePanelDark = Color(0xFF111827)
val ConsoleElevatedDark = Color(0xFF162032)
val ConsoleBorderDark = Color(0xFF24324A)
val ConsoleTextPrimaryDark = Color(0xFFF1F5F9)
val ConsoleTextMutedDark = Color(0xFF94A3B8)

val ConsoleBgLight = Color(0xFFF3F4F6)
val ConsolePanelLight = Color(0xFFFFFFFF)
val ConsoleElevatedLight = Color(0xFFF9FAFB)
val ConsoleBorderLight = Color(0xFFD1D5DB)
val ConsoleTextPrimaryLight = Color(0xFF111827)
val ConsoleTextMutedLight = Color(0xFF4B5563)

val CommandEmerald = Color(0xFF10B981)
val CommandEmeraldDark = Color(0xFF059669)
val CommandGold = Color(0xFFF59E0B)
val CommandCyan = Color(0xFF06B6D4)
val CommandRose = Color(0xFFEF4444)
val CommandViolet = Color(0xFF8B5CF6)

@Composable
fun AlMahalaAdminTheme(
    darkTheme: Boolean = true,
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
            primary = CommandEmerald,
            secondary = CommandGold,
            tertiary = CommandCyan,
            background = ConsoleBgDark,
            surface = ConsolePanelDark,
            surfaceVariant = ConsoleElevatedDark,
            outline = ConsoleBorderDark,
            onPrimary = Color(0xFF042F2E),
            onBackground = ConsoleTextPrimaryDark,
            onSurface = ConsoleTextPrimaryDark
        )
    } else {
        lightColorScheme(
            primary = CommandEmeraldDark,
            secondary = CommandGold,
            tertiary = CommandCyan,
            background = ConsoleBgLight,
            surface = ConsolePanelLight,
            surfaceVariant = ConsoleElevatedLight,
            outline = ConsoleBorderLight,
            onPrimary = Color.White,
            onBackground = ConsoleTextPrimaryLight,
            onSurface = ConsoleTextPrimaryLight
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
