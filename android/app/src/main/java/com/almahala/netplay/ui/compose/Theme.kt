package com.almahala.netplay.ui.compose

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.almahala.netplay.AppSettingsManager

// Native Facebook Messenger font stack on Android (Roboto + Noto Sans Arabic)
val TajawalFontFamily = FontFamily.SansSerif

val MessengerTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    )
)

// Classic Theme Palette Tokens (preserved 100%)
val PrimaryBlue = Color(0xFF2563EB)
val DarkPrimaryBlue = Color(0xFF3B82F6)
val LightBg = Color(0xFFFFFFFF) // Default clean white background
val LightSurface = Color(0xFFFFFFFF)
val LightPillBg = Color(0xFFF1F5F9)
val TextPrimary = Color(0xFF0F172A)
val TextSecondary = Color(0xFF64748B)
val LightBorder = Color(0xFFE2E8F0)

val PureWhiteBg = Color(0xFFFFFFFF)
val StoriesBg = Color(0xFFF0F6FF)
val LoginBg = Color(0xFFF0F6FF)
val SlateLightBg = Color(0xFFF8FAFC)
val DarkSapphireBg = Color(0xFF0F172A)

// Modern, sleek dark theme (داكن عصري ومريح للعين، ليس أسود قاتم)
val DarkBg = Color(0xFF0F172A) // Rich slate navy background (not pitch black)
val DarkSurface = Color(0xFF1E293B) // Slate-800 for cards, surfaces and toolbars
val DarkSurfaceVariant = Color(0xFF28334E) // Elevated card background
val DarkTextPrimary = Color(0xFFF8FAFC)
val DarkTextSecondary = Color(0xFF94A3B8)
val DarkBorder = Color(0xFF334155) // Slate-700 border

// Blue Glass Theme Tokens (الثيم الأزرق الزجاجي — خفيف ومريح للعين)
val BlueGlassPrimary = Color(0xFF0878F9)
val BlueGlassLight = Color(0xFF5FB8FF)
val BlueGlassDark = Color(0xFF0A4DC2)
val BlueGlassBg = Color(0xFFF6FAFF)
val BlueGlassSurface = Color(0xE8FFFFFF)
val BlueGlassSurfaceSolid = Color(0xF8FFFFFF)
val BlueGlassSurfaceSoft = Color(0xFFEDF5FF)
val BlueGlassBorder = Color(0xFFCDE2FD)
val BlueGlassBorderStrong = Color(0xFF91C7FF)
val BlueGlassTextPrimary = Color(0xFF101B35)
val BlueGlassTextSecondary = Color(0xFF58749C)
val BlueGlassGlow = Color(0x360878F9)

val PrimaryAccent = Color(0xFF2563EB)
val SecondaryAccent = Color(0xFF3B82F6)
val OnlineIndicator = Color(0xFF10B981)
val UnreadBadge = Color(0xFF2563EB)
val DarkBackground = Color(0xFF0F172A)
val LightBackground = Color(0xFFFFFFFF)

val HeaderGradientStart = Color(0xFF2563EB)
val HeaderGradientEnd = Color(0xFF1D4ED8)
val PrimaryHeaderGradient = Brush.verticalGradient(
    colors = listOf(HeaderGradientStart, HeaderGradientEnd)
)
val BlueGlassActionGradient = Brush.linearGradient(
    colors = listOf(BlueGlassLight, BlueGlassPrimary, BlueGlassDark)
)

/**
 * Central Design Tokens provided via CompositionLocal so all screens,
 * dialogs, navigation bars, and cards stay synchronized with the active theme.
 */
data class AppDesignTokens(
    val isDark: Boolean,
    val isBlueGlass: Boolean,
    val primary: Color,
    val primaryLight: Color,
    val primaryDark: Color,
    val primarySoft: Color,
    val background: Color,
    val surface: Color,
    val surfaceSolid: Color,
    val surfaceVariant: Color,
    val pillBg: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val glow: Color,
    val dialogContainer: Color,
    val navBarBg: Color,
    val navBarBorder: Color
)

private fun resolveAccentOverride(accentHex: String): Color? {
    val clean = accentHex.trim()
    if (clean.isEmpty() || clean.equals("#0878F9", true) || clean.equals("#7B5DFF", true)) return null
    return try {
        Color(android.graphics.Color.parseColor(clean))
    } catch (_: Throwable) {
        null
    }
}

fun buildAppTokens(
    isDark: Boolean,
    isBlueGlass: Boolean,
    lightBg: Color,
    accentHex: String = AppSettingsManager.accentColorState.value
): AppDesignTokens {
    val accent = resolveAccentOverride(accentHex)
    return when {
        isDark -> {
            val p = accent ?: DarkPrimaryBlue
            AppDesignTokens(
                isDark = true,
                isBlueGlass = false,
                primary = p,
                primaryLight = androidx.compose.ui.graphics.lerp(p, Color.White, 0.25f),
                primaryDark = androidx.compose.ui.graphics.lerp(p, Color.Black, 0.22f),
                primarySoft = p.copy(alpha = 0.22f),
                background = DarkBg,
                surface = DarkSurface,
                surfaceSolid = DarkSurface,
                surfaceVariant = DarkSurfaceVariant,
                pillBg = DarkSurfaceVariant,
                border = DarkBorder,
                borderStrong = Color(0xFF475569),
                textPrimary = DarkTextPrimary,
                textSecondary = DarkTextSecondary,
                glow = p.copy(alpha = 0.22f),
                dialogContainer = DarkSurface,
                navBarBg = DarkSurface,
                navBarBorder = DarkBorder
            )
        }
        isBlueGlass -> {
            val p = accent ?: BlueGlassPrimary
            val pLight = if (accent != null) androidx.compose.ui.graphics.lerp(accent, Color.White, 0.34f) else BlueGlassLight
            val pDark = if (accent != null) androidx.compose.ui.graphics.lerp(accent, Color.Black, 0.24f) else BlueGlassDark
            val pSoft = if (accent != null) accent.copy(alpha = 0.11f) else BlueGlassSurfaceSoft
            AppDesignTokens(
                isDark = false,
                isBlueGlass = true,
                primary = p,
                primaryLight = pLight,
                primaryDark = pDark,
                primarySoft = pSoft,
                background = BlueGlassBg,
                surface = BlueGlassSurface,
                surfaceSolid = BlueGlassSurfaceSolid,
                surfaceVariant = Color(0xCCF0F6FF),
                pillBg = Color(0xF0FFFFFF),
                border = if (accent != null) accent.copy(alpha = 0.26f) else BlueGlassBorder,
                borderStrong = if (accent != null) accent.copy(alpha = 0.45f) else BlueGlassBorderStrong,
                textPrimary = BlueGlassTextPrimary,
                textSecondary = BlueGlassTextSecondary,
                glow = p.copy(alpha = 0.22f),
                dialogContainer = Color(0xF9F8FBFF),
                navBarBg = Color(0xF0FFFFFF),
                navBarBorder = Color(0xFFD2E4FD)
            )
        }
        else -> {
            val p = accent ?: PrimaryBlue
            AppDesignTokens(
                isDark = false,
                isBlueGlass = false,
                primary = p,
                primaryLight = androidx.compose.ui.graphics.lerp(p, Color.White, 0.28f),
                primaryDark = androidx.compose.ui.graphics.lerp(p, Color.Black, 0.20f),
                primarySoft = p.copy(alpha = 0.10f),
                background = lightBg,
                surface = LightSurface,
                surfaceSolid = LightSurface,
                surfaceVariant = SlateLightBg,
                pillBg = Color(0xFFEEF4FB),
                border = LightBorder,
                borderStrong = Color(0xFFCBD5E1),
                textPrimary = TextPrimary,
                textSecondary = TextSecondary,
                glow = p.copy(alpha = 0.14f),
                dialogContainer = Color.White,
                navBarBg = Color.White,
                navBarBorder = LightBorder
            )
        }
    }
}

val LocalAppTokens = compositionLocalOf {
    buildAppTokens(isDark = false, isBlueGlass = true, lightBg = BlueGlassBg, accentHex = "#0878F9")
}

@Composable
fun appTokens(): AppDesignTokens = LocalAppTokens.current

@Composable
fun isBlueGlassTheme(): Boolean {
    val mode = AppSettingsManager.themeModeState.value
    val bg = AppSettingsManager.bgThemeState.value
    val systemDark = isSystemInDarkTheme()
    return when (mode) {
        "blue_glass" -> true
        "dark" -> false
        "system" -> !systemDark && bg == "blue_glass"
        else -> bg == "blue_glass"
    }
}

@Composable
fun isAppInDarkTheme(): Boolean {
    val currentThemeSetting = AppSettingsManager.themeModeState.value
    return when (currentThemeSetting) {
        "dark" -> true
        "light", "blue_glass" -> false
        else -> isSystemInDarkTheme()
    }
}

@Composable
fun getAppScreenBackground(): Color {
    val currentThemeSetting = AppSettingsManager.themeModeState.value
    if (currentThemeSetting == "dark" || (currentThemeSetting == "system" && isSystemInDarkTheme())) {
        return DarkBg
    }
    if (currentThemeSetting == "blue_glass" || AppSettingsManager.bgThemeState.value == "blue_glass") {
        return BlueGlassBg
    }
    return when (AppSettingsManager.bgThemeState.value) {
        "login" -> LoginBg
        "stories" -> StoriesBg
        "slate_light" -> SlateLightBg
        else -> PureWhiteBg // Default is Pure White
    }
}

@Composable
fun NetPlayTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        AppSettingsManager.initIfNeeded(view.context)
    }

    val currentThemeSetting = AppSettingsManager.themeModeState.value
    val isDark = when (currentThemeSetting) {
        "dark" -> true
        "light", "blue_glass" -> false
        else -> isSystemInDarkTheme() || darkTheme
    }
    val isBlueGlass = !isDark && (
        currentThemeSetting == "blue_glass" || AppSettingsManager.bgThemeState.value == "blue_glass"
    )
    val resolvedLightBg = when {
        isBlueGlass -> BlueGlassBg
        AppSettingsManager.bgThemeState.value == "login" -> LoginBg
        AppSettingsManager.bgThemeState.value == "stories" -> StoriesBg
        AppSettingsManager.bgThemeState.value == "slate_light" -> SlateLightBg
        else -> PureWhiteBg
    }
    val tokens = buildAppTokens(
        isDark = isDark,
        isBlueGlass = isBlueGlass,
        lightBg = resolvedLightBg,
        accentHex = AppSettingsManager.accentColorState.value
    )

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    window.isStatusBarContrastEnforced = false
                    window.isNavigationBarContrastEnforced = false
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !isDark
                insetsController.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = tokens.primary,
            secondary = tokens.primaryLight,
            background = tokens.background,
            surface = tokens.surface,
            surfaceVariant = tokens.surfaceVariant,
            outline = tokens.border,
            onPrimary = Color.White,
            onBackground = tokens.textPrimary,
            onSurface = tokens.textPrimary,
            onSurfaceVariant = tokens.textSecondary
        )
    } else {
        lightColorScheme(
            primary = tokens.primary,
            primaryContainer = tokens.primarySoft,
            secondary = tokens.primaryLight,
            background = tokens.background,
            surface = tokens.surfaceSolid,
            surfaceVariant = tokens.surfaceVariant,
            outline = tokens.border,
            onPrimary = Color.White,
            onBackground = tokens.textPrimary,
            onSurface = tokens.textPrimary,
            onSurfaceVariant = tokens.textSecondary
        )
    }

    CompositionLocalProvider(LocalAppTokens provides tokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MessengerTypography,
            content = content
        )
    }
}
