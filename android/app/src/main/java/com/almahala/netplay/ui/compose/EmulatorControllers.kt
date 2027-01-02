package com.almahala.netplay.ui.compose

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.res.Configuration
import com.almahala.netplay.input.PS1InputFrame
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class EmulatorControllerStyle(
    val id: String,
    val labelAr: String,
    val shortAr: String,
    val badgeEn: String,
    val accentColor: Color,
    val shellTop: Color,
    val shellBottom: Color
) {
    PLAYSTATION(
        id = "playstation",
        labelAr = "بلايستيشن (PS1 / PS2 / PSP)",
        shortAr = "بلايستيشن",
        badgeEn = "DUALSHOCK",
        accentColor = Color(0xFF3B82F6),
        shellTop = Color(0xFF1E293B),
        shellBottom = Color(0xFF0F172A)
    ),
    SEGA(
        id = "sega",
        labelAr = "سيجا 6 أزرار (Genesis / MD)",
        shortAr = "سيجا",
        badgeEn = "SEGA 6-BTN",
        accentColor = Color(0xFF06B6D4),
        shellTop = Color(0xFF0F2537),
        shellBottom = Color(0xFF09131F)
    ),
    NINTENDO(
        id = "nintendo",
        labelAr = "نينتندو (SNES / GBA / NDS)",
        shortAr = "نينتندو",
        badgeEn = "NINTENDO",
        accentColor = Color(0xFFEF4444),
        shellTop = Color(0xFF2B2D38),
        shellBottom = Color(0xFF181A22)
    ),
    ARCADE(
        id = "arcade",
        labelAr = "أركيد قتالي 6 أزرار",
        shortAr = "أركيد",
        badgeEn = "ARCADE FIGHT",
        accentColor = Color(0xFFF59E0B),
        shellTop = Color(0xFF271E12),
        shellBottom = Color(0xFF140F09)
    );

    fun next(): EmulatorControllerStyle {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    companion object {
        fun fromId(id: String?): EmulatorControllerStyle {
            return entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: PLAYSTATION
        }

        fun defaultForPlatform(platform: String?): EmulatorControllerStyle {
            val p = platform?.trim()?.lowercase().orEmpty()
            return when {
                p.contains("genesis") || p.contains("megadrive") || p.contains("sega") || p == "sms" || p == "gg" || p == "32x" -> SEGA
                p.contains("snes") || p.contains("nes") || p.contains("gba") || p.contains("gbc") || p == "gb" || p.contains("n64") || p.contains("nds") || p == "ds" -> NINTENDO
                p.contains("arcade") || p.contains("fbneo") || p.contains("mame") || p.contains("neogeo") -> ARCADE
                else -> PLAYSTATION
            }
        }
    }
}

enum class MovementPadMode(
    val id: String,
    val shortAr: String
) {
    DPAD("dpad", "أسهم"),
    JOYSTICK("joystick", "دائري");

    fun toggle(): MovementPadMode = if (this == DPAD) JOYSTICK else DPAD

    companion object {
        fun fromId(id: String?): MovementPadMode {
            return entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DPAD
        }
    }
}

enum class VideoQualityMode(
    val code: Int,
    val shortAr: String,
    val titleAr: String,
    val descAr: String
) {
    STANDARD(0, "قياسي", "قياسي (سريع)", "الدقة الأصلية للمحاكي بأعلى سرعة وأقل استهلاك."),
    HD_SHARP(1, "HD حاد", "HD محسّن حاد (2x)", "رفع دقة العرض 2x مع تنقية الحواف لألعاب Sega وPS1 وPSP وPS2."),
    ULTRA(2, "فائق 2x", "فائق الوضوح (Scale2x / 3x)", "تنعيم وتكبير Scale2x للألعاب الكلاسيكية ورفع الدقة الداخلية للمشغلات الحديثة.");

    companion object {
        fun fromCode(code: Int): VideoQualityMode = entries.firstOrNull { it.code == code } ?: STANDARD
    }
}

enum class NdsScreenLayout(
    val code: Int,
    val shortAr: String,
    val titleAr: String
) {
    TOP_BOTTOM(0, "عمودي", "فوق / تحت (أصلي)"),
    LEFT_RIGHT(1, "أفقي", "جنباً إلى جنب"),
    HYBRID_TOP(2, "علوية كبيرة", "هجين (العلوية كبيرة)"),
    HYBRID_BOTTOM(3, "سفلية كبيرة", "هجين (اللمس كبيرة)"),
    TOP_ONLY(4, "علوية فقط", "الشاشة العلوية فقط"),
    BOTTOM_ONLY(5, "لمس فقط", "شاشة اللمس فقط"),
    BOTTOM_TOP(6, "معكوس عمودي", "تحت / فوق (معكوس)"),
    RIGHT_LEFT(7, "معكوس أفقي", "يمين / يسار (معكوس)");

    fun next(): NdsScreenLayout {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    fun swap(): NdsScreenLayout = when (this) {
        TOP_BOTTOM -> BOTTOM_TOP
        BOTTOM_TOP -> TOP_BOTTOM
        LEFT_RIGHT -> RIGHT_LEFT
        RIGHT_LEFT -> LEFT_RIGHT
        HYBRID_TOP -> HYBRID_BOTTOM
        HYBRID_BOTTOM -> HYBRID_TOP
        TOP_ONLY -> BOTTOM_ONLY
        BOTTOM_ONLY -> TOP_ONLY
    }

    companion object {
        fun fromCode(code: Int): NdsScreenLayout = entries.firstOrNull { it.code == code } ?: TOP_BOTTOM
    }
}

object GameControlPrefs {
    private const val PREFS_NAME = "almahala_game_controls_v1"
    private const val KEY_CONTROLLER_STYLE = "controller_style"
    private const val KEY_MOVEMENT_MODE = "movement_mode"
    private const val KEY_VIDEO_QUALITY = "video_quality"
    private const val KEY_DPAD_SCALE = "dpad_scale"
    private const val KEY_ACTION_SCALE = "action_scale"
    private const val KEY_CONTROLS_ALPHA = "controls_alpha"
    private const val KEY_HAPTIC = "haptic_enabled"
    private const val KEY_SHOW_TOUCH = "show_touch_controls"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getControllerStyle(context: Context): EmulatorControllerStyle? {
        val raw = prefs(context).getString(KEY_CONTROLLER_STYLE, null) ?: return null
        return EmulatorControllerStyle.fromId(raw)
    }

    fun setControllerStyle(context: Context, style: EmulatorControllerStyle) {
        prefs(context).edit().putString(KEY_CONTROLLER_STYLE, style.id).apply()
    }

    fun getMovementMode(context: Context): MovementPadMode {
        return MovementPadMode.fromId(prefs(context).getString(KEY_MOVEMENT_MODE, MovementPadMode.DPAD.id))
    }

    fun setMovementMode(context: Context, mode: MovementPadMode) {
        prefs(context).edit().putString(KEY_MOVEMENT_MODE, mode.id).apply()
    }

    fun getVideoQuality(context: Context): Int {
        return prefs(context).getInt(KEY_VIDEO_QUALITY, VideoQualityMode.HD_SHARP.code).coerceIn(0, 2)
    }

    fun setVideoQuality(context: Context, code: Int) {
        prefs(context).edit().putInt(KEY_VIDEO_QUALITY, code.coerceIn(0, 2)).apply()
    }

    fun getDpadScale(context: Context): Float = prefs(context).getFloat(KEY_DPAD_SCALE, 1.0f).coerceIn(0.75f, 1.4f)
    fun setDpadScale(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DPAD_SCALE, value.coerceIn(0.75f, 1.4f)).apply()
    }

    fun getActionScale(context: Context): Float = prefs(context).getFloat(KEY_ACTION_SCALE, 1.0f).coerceIn(0.75f, 1.4f)
    fun setActionScale(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_ACTION_SCALE, value.coerceIn(0.75f, 1.4f)).apply()
    }

    fun getControlsAlpha(context: Context): Float = prefs(context).getFloat(KEY_CONTROLS_ALPHA, 0.78f).coerceIn(0.25f, 1.0f)
    fun setControlsAlpha(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_CONTROLS_ALPHA, value.coerceIn(0.25f, 1.0f)).apply()
    }

    fun getHaptic(context: Context): Boolean = prefs(context).getBoolean(KEY_HAPTIC, true)
    fun setHaptic(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTIC, enabled).apply()
    }

    fun getShowTouch(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_TOUCH, true)
    fun setShowTouch(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_TOUCH, show).apply()
    }

    // Managed PPSSPP (PSP) & Universal Speed Lock Preferences
    private const val KEY_PSP_RES_SCALE = "psp_res_scale"
    private const val KEY_PSP_FRAMESKIP = "psp_frameskip"
    private const val KEY_PSP_ANISO = "psp_aniso"
    private const val KEY_PSP_TEX_SCALE = "psp_tex_scale"
    private const val KEY_GAME_SPEED_PCT = "game_speed_pct"

    fun getPspResScale(context: Context): Int = prefs(context).getInt(KEY_PSP_RES_SCALE, 2).coerceIn(1, 4)
    fun setPspResScale(context: Context, scale: Int) {
        prefs(context).edit().putInt(KEY_PSP_RES_SCALE, scale.coerceIn(1, 4)).apply()
    }

    fun getPspFrameSkip(context: Context): Int = prefs(context).getInt(KEY_PSP_FRAMESKIP, 0).coerceIn(0, 2)
    fun setPspFrameSkip(context: Context, skip: Int) {
        prefs(context).edit().putInt(KEY_PSP_FRAMESKIP, skip.coerceIn(0, 2)).apply()
    }

    fun getPspAniso(context: Context): Int = prefs(context).getInt(KEY_PSP_ANISO, 4).let {
        if (it == 0 || it == 4 || it == 8 || it == 16) it else 4
    }
    fun setPspAniso(context: Context, aniso: Int) {
        val clean = if (aniso == 0 || aniso == 4 || aniso == 8 || aniso == 16) aniso else 4
        prefs(context).edit().putInt(KEY_PSP_ANISO, clean).apply()
    }

    fun getPspTexScale(context: Context): Int = prefs(context).getInt(KEY_PSP_TEX_SCALE, 1).coerceIn(1, 3)
    fun setPspTexScale(context: Context, scale: Int) {
        prefs(context).edit().putInt(KEY_PSP_TEX_SCALE, scale.coerceIn(1, 3)).apply()
    }

    // 100 = exact core speed, 90 = balanced, 83 = 50Hz PAL lock, 75 = slower
    fun getGameSpeedPercent(context: Context): Int = prefs(context).getInt(KEY_GAME_SPEED_PCT, 100).coerceIn(60, 100)
    fun setGameSpeedPercent(context: Context, pct: Int) {
        prefs(context).edit().putInt(KEY_GAME_SPEED_PCT, pct.coerceIn(60, 100)).apply()
    }

    // Nintendo DS / DSi (melonDS + DeSmuME) Preferences
    private const val KEY_NDS_LAYOUT = "nds_layout_mode"
    private const val KEY_NDS_GAP = "nds_screen_gap"
    private const val KEY_NDS_CONSOLE_MODE = "nds_console_mode"

    fun getNdsLayoutMode(context: Context): Int = prefs(context).getInt(KEY_NDS_LAYOUT, 0).coerceIn(0, 7)
    fun setNdsLayoutMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_NDS_LAYOUT, mode.coerceIn(0, 7)).apply()
    }

    fun getNdsScreenGap(context: Context): Int = prefs(context).getInt(KEY_NDS_GAP, 0).coerceIn(0, 90)
    fun setNdsScreenGap(context: Context, gap: Int) {
        prefs(context).edit().putInt(KEY_NDS_GAP, gap.coerceIn(0, 90)).apply()
    }

    fun getNdsConsoleMode(context: Context): Int = prefs(context).getInt(KEY_NDS_CONSOLE_MODE, 0).let { if (it == 1) 1 else 0 }
    fun setNdsConsoleMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_NDS_CONSOLE_MODE, if (mode == 1) 1 else 0).apply()
    }

    // Per-group freely draggable gamepad layout offsets (separate saved layouts for Portrait & Landscape!)
    private fun grpKey(groupId: String, isPortrait: Boolean, axis: String): String =
        "grp_${groupId}_${if (isPortrait) "p" else "l"}_$axis"

    fun getGroupOffset(context: Context, groupId: String, isPortrait: Boolean): Offset {
        val p = prefs(context)
        return Offset(
            x = p.getFloat(grpKey(groupId, isPortrait, "x"), 0f),
            y = p.getFloat(grpKey(groupId, isPortrait, "y"), 0f)
        )
    }

    fun setGroupOffset(context: Context, groupId: String, isPortrait: Boolean, x: Float, y: Float) {
        prefs(context).edit()
            .putFloat(grpKey(groupId, isPortrait, "x"), x)
            .putFloat(grpKey(groupId, isPortrait, "y"), y)
            .apply()
    }

    fun resetAllGroupOffsets(context: Context, isPortrait: Boolean) {
        val editor = prefs(context).edit()
        for (g in GamepadGroupId.entries) {
            editor.remove(grpKey(g.id, isPortrait, "x"))
            editor.remove(grpKey(g.id, isPortrait, "y"))
        }
        editor.apply()
    }
}

enum class GamepadGroupId(val id: String, val labelAr: String) {
    SHOULDER_LEFT("sh_l", "شفتات يسار"),
    SHOULDER_RIGHT("sh_r", "شفتات يمين"),
    DPAD("dpad", "الاتجاهات"),
    MENU("menu", "ستارت / سيلكت"),
    ACTIONS("actions", "الأزرار")
}

@Composable
private fun DraggableControlGroupBox(
    group: GamepadGroupId,
    isEditing: Boolean,
    isPortrait: Boolean,
    accentColor: Color,
    layoutRevision: Int,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    var offX by remember(group, isPortrait, layoutRevision) {
        mutableFloatStateOf(GameControlPrefs.getGroupOffset(context, group.id, isPortrait).x)
    }
    var offY by remember(group, isPortrait, layoutRevision) {
        mutableFloatStateOf(GameControlPrefs.getGroupOffset(context, group.id, isPortrait).y)
    }
    var isDragging by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .absoluteOffset { IntOffset(offX.roundToInt(), offY.roundToInt()) }
            .then(
                if (isEditing) {
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isDragging) accentColor.copy(alpha = 0.24f) else Color(0xFF0F172A).copy(alpha = 0.42f)
                        )
                        .border(
                            width = if (isDragging) 1.8.dp else 1.2.dp,
                            color = if (isDragging) Color(0xFF93C5FD) else accentColor.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .padding(4.dp)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
        if (isEditing) {
            // Top drag-catcher layer ABOVE buttons so dragging ALWAYS works cleanly without triggering button clicks!
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Transparent)
                    .pointerInput(group, isPortrait) {
                        detectDragGestures(
                            onDragStart = { isDragging = true },
                            onDragCancel = {
                                isDragging = false
                                GameControlPrefs.setGroupOffset(context, group.id, isPortrait, offX, offY)
                            },
                            onDragEnd = {
                                isDragging = false
                                GameControlPrefs.setGroupOffset(context, group.id, isPortrait, offX, offY)
                            },
                            onDrag = { change, drag ->
                                change.consume()
                                offX = (offX + drag.x).coerceIn(-650f, 650f)
                                offY = (offY + drag.y).coerceIn(-900f, 260f)
                            }
                        )
                    }
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xE60B1220),
                border = BorderStroke(0.7.dp, accentColor.copy(alpha = 0.9f)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenWith,
                        contentDescription = null,
                        tint = Color(0xFF93C5FD),
                        modifier = Modifier.size(9.dp)
                    )
                    Text(
                        text = group.labelAr,
                        fontSize = 7.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = TajawalFontFamily,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private const val DIR_MASK_ALL =
    PS1InputFrame.BTN_UP or PS1InputFrame.BTN_DOWN or PS1InputFrame.BTN_LEFT or PS1InputFrame.BTN_RIGHT

/**
 * Computes exact 8-way direction bitmask from a touch offset relative to pad center.
 * Supports true diagonal combos (Forward+Up, Forward+Down, Back+Up, Back+Down)
 * with slightly generous diagonal zones for fighting games like Mortal Kombat.
 */
private fun computeEightWayMask(dx: Float, dy: Float, radius: Float, deadZoneRatio: Float): Int {
    if (radius <= 1f) return 0
    val dist = hypot(dx, dy)
    if (dist < radius * deadZoneRatio) return 0

    // Angle in degrees: 0° = Right, 90° = Down, -90° = Up, ±180° = Left
    val deg = atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI)
    return when {
        deg in -20.0..20.0 -> PS1InputFrame.BTN_RIGHT
        deg > 20.0 && deg < 70.0 -> PS1InputFrame.BTN_RIGHT or PS1InputFrame.BTN_DOWN
        deg in 70.0..110.0 -> PS1InputFrame.BTN_DOWN
        deg > 110.0 && deg < 160.0 -> PS1InputFrame.BTN_LEFT or PS1InputFrame.BTN_DOWN
        deg >= 160.0 || deg <= -160.0 -> PS1InputFrame.BTN_LEFT
        deg > -160.0 && deg < -110.0 -> PS1InputFrame.BTN_LEFT or PS1InputFrame.BTN_UP
        deg in -110.0..-70.0 -> PS1InputFrame.BTN_UP
        else -> PS1InputFrame.BTN_RIGHT or PS1InputFrame.BTN_UP
    }
}

/**
 * Minimal crisp icon-only glyph representing each console controller layout.
 */
@Composable
private fun ConsoleStyleMiniGlyph(
    style: EmulatorControllerStyle,
    active: Boolean,
    sizeDp: Dp
) {
    Canvas(modifier = Modifier.size(sizeDp)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val fg = if (active) Color.White else style.accentColor
        val muted = if (active) Color.White.copy(alpha = 0.72f) else style.accentColor.copy(alpha = 0.55f)
        when (style) {
            EmulatorControllerStyle.PLAYSTATION -> {
                // Iconic 4-button diamond (△ ○ × □)
                val r = w * 0.14f
                val off = w * 0.27f
                drawCircle(color = if (active) Color(0xFF86EFAC) else Color(0xFF22C55E), radius = r, center = Offset(cx, cy - off))
                drawCircle(color = if (active) Color(0xFF93C5FD) else Color(0xFF3B82F6), radius = r, center = Offset(cx, cy + off))
                drawCircle(color = if (active) Color(0xFFF9A8D4) else Color(0xFFEC4899), radius = r, center = Offset(cx - off, cy))
                drawCircle(color = if (active) Color(0xFFFCA5A5) else Color(0xFFEF4444), radius = r, center = Offset(cx + off, cy))
            }
            EmulatorControllerStyle.SEGA -> {
                // Classic Sega Genesis 6-button curved arcade cluster
                val r = w * 0.115f
                val dx = w * 0.26f
                drawCircle(color = muted, radius = r * 0.9f, center = Offset(cx - dx, cy - h * 0.10f))
                drawCircle(color = muted, radius = r * 0.9f, center = Offset(cx, cy - h * 0.19f))
                drawCircle(color = muted, radius = r * 0.9f, center = Offset(cx + dx, cy - h * 0.26f))
                drawCircle(color = fg, radius = r * 1.05f, center = Offset(cx - dx, cy + h * 0.20f))
                drawCircle(color = fg, radius = r * 1.05f, center = Offset(cx, cy + h * 0.11f))
                drawCircle(color = fg, radius = r * 1.05f, center = Offset(cx + dx, cy + h * 0.04f))
            }
            EmulatorControllerStyle.NINTENDO -> {
                // Retro SNES / Nintendo rounded cross + colored A/B
                val armW = w * 0.22f
                val armL = w * 0.68f
                drawRoundRect(
                    color = fg,
                    topLeft = Offset(cx - armW / 2f, cy - armL / 2f),
                    size = androidx.compose.ui.geometry.Size(armW, armL),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                )
                drawRoundRect(
                    color = fg,
                    topLeft = Offset(cx - armL / 2f, cy - armW / 2f),
                    size = androidx.compose.ui.geometry.Size(armL, armW),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                )
            }
            EmulatorControllerStyle.ARCADE -> {
                // Arcade fight stick (ball top + shaft + base)
                drawCircle(color = fg, radius = w * 0.22f, center = Offset(cx, cy - h * 0.20f))
                drawLine(
                    color = fg,
                    start = Offset(cx, cy),
                    end = Offset(cx, cy + h * 0.26f),
                    strokeWidth = w * 0.13f
                )
                drawRoundRect(
                    color = muted,
                    topLeft = Offset(w * 0.16f, cy + h * 0.20f),
                    size = androidx.compose.ui.geometry.Size(w * 0.68f, h * 0.18f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                )
            }
        }
    }
}

/**
 * Single unified, sleek, icon-only controller toolbar combining:
 * - 4 Controller layout icons (PlayStation / Sega 6-Btn / Nintendo / Arcade)
 * - Compact segmented movement toggle (8-Way D-Pad / Circular Joystick)
 * - Optional right-side action icons (Sync, Fullscreen/Play, Settings Gear)
 * Zero text clutter, zero overlapping buttons, fits cleanly on one line.
 */
@Composable
fun ControllerQuickSwitcherBar(
    selectedStyle: EmulatorControllerStyle,
    movementMode: MovementPadMode,
    isDark: Boolean,
    compact: Boolean = false,
    isGameRunning: Boolean = false,
    showPadSettings: Boolean = false,
    onSelectStyle: (EmulatorControllerStyle) -> Unit,
    onMovementModeChange: (MovementPadMode) -> Unit,
    onResyncNow: (() -> Unit)? = null,
    onFullscreenToggle: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val barBg = if (isDark) Color(0xFF0F172A).copy(alpha = if (compact) 0.78f else 0.96f)
        else Color.White.copy(alpha = if (compact) 0.88f else 1f)
    val barBorder = if (isDark) Color(0xFF334155) else Color(0xFFE2EAFD)
    val subtleBg = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)
    val btnHeight = if (compact) 28.dp else 32.dp
    val iconCellW = if (compact) 30.dp else 34.dp
    val glyphSize = if (compact) 15.dp else 17.dp

    Surface(
        shape = RoundedCornerShape(if (compact) 12.dp else 14.dp),
        color = barBg,
        border = BorderStroke(1.dp, barBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 4.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Controller layout icons (PlayStation / Sega / Nintendo / Arcade)
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EmulatorControllerStyle.entries.forEach { style ->
                    val active = style == selectedStyle
                    Box(
                        modifier = Modifier
                            .size(width = iconCellW, height = btnHeight)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) style.accentColor else subtleBg)
                            .border(
                                width = if (active) 1.2.dp else 0.8.dp,
                                color = if (active) Color.White.copy(alpha = 0.65f) else barBorder,
                                shape = RoundedCornerShape(9.dp)
                            )
                            .clickable { onSelectStyle(style) },
                        contentAlignment = Alignment.Center
                    ) {
                        ConsoleStyleMiniGlyph(style = style, active = active, sizeDp = glyphSize)
                    }
                }
            }

            // Hairline divider
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(btnHeight - 10.dp)
                    .background(barBorder)
            )

            // 2. Segmented Movement Toggle (8-Way D-Pad vs Circular Analog Joystick)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(subtleBg)
                    .border(0.9.dp, selectedStyle.accentColor.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MovementPadMode.entries.forEach { mode ->
                    val active = mode == movementMode
                    Box(
                        modifier = Modifier
                            .size(width = if (compact) 28.dp else 30.dp, height = btnHeight - 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) selectedStyle.accentColor else Color.Transparent)
                            .clickable { onMovementModeChange(mode) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (mode == MovementPadMode.DPAD) Icons.Default.ControlCamera else Icons.Default.RadioButtonChecked,
                            contentDescription = mode.shortAr,
                            tint = if (active) Color.White else (if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)),
                            modifier = Modifier.size(if (compact) 15.dp else 16.dp)
                        )
                    }
                }
            }

            // 3. Action icons (Sync, Fullscreen/Play, Settings Gear) when supplied
            if (onFullscreenToggle != null || onSettingsClick != null || (isGameRunning && onResyncNow != null)) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(btnHeight - 10.dp)
                        .background(barBorder)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isGameRunning && onResyncNow != null) {
                        Box(
                            modifier = Modifier
                                .size(btnHeight)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981).copy(alpha = 0.14f))
                                .border(1.dp, Color(0xFF10B981).copy(alpha = 0.45f), CircleShape)
                                .clickable { onResyncNow() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = "مزامنة فورية",
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    if (onFullscreenToggle != null) {
                        Box(
                            modifier = Modifier
                                .size(btnHeight)
                                .clip(CircleShape)
                                .background(Color(0xFF2563EB).copy(alpha = 0.12f))
                                .border(1.dp, Color(0xFF2563EB).copy(alpha = 0.38f), CircleShape)
                                .clickable { onFullscreenToggle() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isGameRunning) Icons.Default.Fullscreen else Icons.Default.PlayArrow,
                                contentDescription = if (isGameRunning) "ملء الشاشة" else "تشغيل",
                                tint = Color(0xFF2563EB),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    if (onSettingsClick != null) {
                        Box(
                            modifier = Modifier
                                .size(btnHeight)
                                .clip(CircleShape)
                                .background(if (showPadSettings) Color(0xFF2563EB) else subtleBg)
                                .border(
                                    1.dp,
                                    if (showPadSettings) Color(0xFF60A5FA) else barBorder,
                                    CircleShape
                                )
                                .clickable { onSettingsClick() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "إعدادات يد التحكم",
                                tint = if (showPadSettings) Color.White else (if (isDark) Color(0xFFE2E8F0) else Color(0xFF334155)),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Video Quality / Upscaling selector card (Standard / HD Sharp 2x / Ultra Scale2x & 3x).
 */
@Composable
fun VideoQualitySelectorSection(
    selectedQualityCode: Int,
    isDark: Boolean,
    onSelectQuality: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Hd, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
            Text(
                text = "دقة ووضوح الصورة (جميع المشغلات)",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VideoQualityMode.entries.forEach { mode ->
                val active = mode.code == selectedQualityCode
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) Color(0xFF2563EB) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)),
                    border = BorderStroke(
                        width = if (active) 1.4.dp else 1.dp,
                        color = if (active) Color(0xFF93C5FD) else (if (isDark) DarkBorder else Color(0xFFCBD5E1))
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectQuality(mode.code) }
                ) {
                    Text(
                        text = mode.shortAr,
                        fontSize = 10.5.sp,
                        fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                        fontFamily = TajawalFontFamily,
                        color = if (active) Color.White else (if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                    )
                }
            }
        }

        val currentMode = VideoQualityMode.fromCode(selectedQualityCode)
        Text(
            text = currentMode.descAr,
            fontSize = 9.5.sp,
            fontFamily = TajawalFontFamily,
            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
        )
    }
}

/**
 * Managed PPSSPP (PSP) & Emulator Speed Lock Settings panel inside the Games Room Settings tab.
 * Eliminates ever needing to open PPSSPP's hidden internal menu.
 */
@Composable
private fun PspMiniOptionRow(
    label: String,
    options: List<Pair<Int, String>>,
    selectedValue: Int,
    titleColor: Color,
    chipBgIdle: Color,
    chipBorderIdle: Color,
    chipTextIdle: Color,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = TajawalFontFamily,
            color = titleColor
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            options.forEach { (value, text) ->
                val active = value == selectedValue
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) Color(0xFF2563EB) else chipBgIdle,
                    border = BorderStroke(
                        width = if (active) 1.3.dp else 1.dp,
                        color = if (active) Color(0xFF93C5FD) else chipBorderIdle
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(value) }
                ) {
                    Text(
                        text = text,
                        fontSize = 9.5.sp,
                        fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                        fontFamily = TajawalFontFamily,
                        color = if (active) Color.White else chipTextIdle,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PspAdvancedSettingsSection(
    pspResScale: Int,
    pspFrameSkip: Int,
    pspAniso: Int,
    pspTexScale: Int,
    gameSpeedPercent: Int,
    isDark: Boolean,
    onPspResScaleChange: (Int) -> Unit,
    onPspFrameSkipChange: (Int) -> Unit,
    onPspAnisoChange: (Int) -> Unit,
    onPspTexScaleChange: (Int) -> Unit,
    onGameSpeedPercentChange: (Int) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val titleColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val subColor = if (isDark) DarkTextSecondary else Color(0xFF64748B)
    val chipBgIdle = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)
    val chipBorderIdle = if (isDark) DarkBorder else Color(0xFFCBD5E1)
    val chipTextIdle = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(17.dp))
                Text(
                    text = "إعدادات PSP وتثبيت السرعة",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = titleColor
                )
            }
            Text(
                text = "افتراضي",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = Color(0xFF2563EB),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onResetDefaults() }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        PspMiniOptionRow(
            label = "سرعة اللعب وتثبيت الإطارات (لألعاب كرة القدم):",
            options = listOf(
                100 to "تلقائي",
                90 to "90%",
                83 to "50Hz",
                75 to "75%"
            ),
            selectedValue = gameSpeedPercent,
            titleColor = titleColor,
            chipBgIdle = chipBgIdle,
            chipBorderIdle = chipBorderIdle,
            chipTextIdle = chipTextIdle,
            onSelect = onGameSpeedPercentChange
        )

        PspMiniOptionRow(
            label = "دقة محاكي PSP الداخلية:",
            options = listOf(
                1 to "1× 272p",
                2 to "2× HD",
                3 to "3× FHD",
                4 to "4×"
            ),
            selectedValue = pspResScale,
            titleColor = titleColor,
            chipBgIdle = chipBgIdle,
            chipBorderIdle = chipBorderIdle,
            chipTextIdle = chipTextIdle,
            onSelect = onPspResScaleChange
        )

        PspMiniOptionRow(
            label = "تخطي الإطارات (Frame Skip):",
            options = listOf(
                0 to "0 (ثابت)",
                1 to "1",
                2 to "2"
            ),
            selectedValue = pspFrameSkip,
            titleColor = titleColor,
            chipBgIdle = chipBgIdle,
            chipBorderIdle = chipBorderIdle,
            chipTextIdle = chipTextIdle,
            onSelect = onPspFrameSkipChange
        )

        PspMiniOptionRow(
            label = "تنقية الخامات (Anisotropic):",
            options = listOf(
                0 to "إيقاف",
                4 to "4×",
                8 to "8×",
                16 to "16×"
            ),
            selectedValue = pspAniso,
            titleColor = titleColor,
            chipBgIdle = chipBgIdle,
            chipBorderIdle = chipBorderIdle,
            chipTextIdle = chipTextIdle,
            onSelect = onPspAnisoChange
        )

        PspMiniOptionRow(
            label = "تكبير خامات PSP (xBRZ):",
            options = listOf(
                1 to "إيقاف",
                2 to "2×",
                3 to "3×"
            ),
            selectedValue = pspTexScale,
            titleColor = titleColor,
            chipBgIdle = chipBgIdle,
            chipBorderIdle = chipBorderIdle,
            chipTextIdle = chipTextIdle,
            onSelect = onPspTexScaleChange
        )

        Text(
            text = "تُحفظ إعدادات PPSSPP وتُطبق تلقائياً قبل التشغيل دون الحاجة لقائمة المحاكي الداخلية.",
            fontSize = 9.sp,
            fontFamily = TajawalFontFamily,
            color = subColor
        )
    }
}

/**
 * Enlarged 8-way Multi-Touch D-Pad with seamless sliding and corner diagonal combo support
 * (Forward+Up, Forward+Down, Back+Up, Back+Down for Mortal Kombat & fighting games).
 */
@Composable
fun EightWayDiagonalDpad(
    directionMask: Int,
    accentColor: Color,
    sizeDp: Dp = 152.dp,
    alpha: Float = 1f,
    onDirectionMaskChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val up = (directionMask and PS1InputFrame.BTN_UP) != 0
    val down = (directionMask and PS1InputFrame.BTN_DOWN) != 0
    val left = (directionMask and PS1InputFrame.BTN_LEFT) != 0
    val right = (directionMask and PS1InputFrame.BTN_RIGHT) != 0
    val upLeft = up && left
    val upRight = up && right
    val downLeft = down && left
    val downRight = down && right

    Box(
        modifier = modifier
            .size(sizeDp)
            .alpha(alpha)
            .onSizeChanged { boxSize = it }
            .pointerInput(sizeDp) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val w = boxSize.width.toFloat()
                        val h = boxSize.height.toFloat()
                        val cx = w / 2f
                        val cy = h / 2f
                        val radius = minOf(cx, cy)
                        var combinedMask = 0
                        event.changes.forEach { ch ->
                            if (ch.pressed) {
                                combinedMask = combinedMask or computeEightWayMask(
                                    dx = ch.position.x - cx,
                                    dy = ch.position.y - cy,
                                    radius = radius,
                                    deadZoneRatio = 0.14f
                                )
                                ch.consume()
                            }
                        }
                        onDirectionMaskChange(combinedMask)
                        if (event.changes.none { it.pressed }) {
                            onDirectionMaskChange(0)
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // Outer tactile circular base
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(Color(0xFF090F1D).copy(alpha = 0.78f))
                .border(1.4.dp, if (directionMask != 0) accentColor.copy(alpha = 0.7f) else Color(0xFF334155), CircleShape)
        )

        // Subtle diagonal guide dots (↖ ↗ ↙ ↘) that glow brightly during fighting-game diagonal combos
        val diagPad = sizeDp * 0.145f
        DiagonalIndicatorDot(upLeft, "↖", accentColor, Modifier.align(Alignment.TopStart).padding(diagPad))
        DiagonalIndicatorDot(upRight, "↗", accentColor, Modifier.align(Alignment.TopEnd).padding(diagPad))
        DiagonalIndicatorDot(downLeft, "↙", accentColor, Modifier.align(Alignment.BottomStart).padding(diagPad))
        DiagonalIndicatorDot(downRight, "↘", accentColor, Modifier.align(Alignment.BottomEnd).padding(diagPad))

        // Unified enlarged cross arms
        val armThickness = sizeDp * 0.34f
        val armLength = sizeDp * 0.88f
        Box(
            modifier = Modifier
                .size(width = armThickness, height = armLength)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1F2937))
                .border(0.9.dp, Color(0xFF475569), RoundedCornerShape(10.dp))
        )
        Box(
            modifier = Modifier
                .size(width = armLength, height = armThickness)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1F2937))
                .border(0.9.dp, Color(0xFF475569), RoundedCornerShape(10.dp))
        )

        // Direction caps (larger hit feel & visual clarity)
        val keySize = sizeDp * 0.30f
        val edgePad = sizeDp * 0.055f
        DpadVisualCap("▲", up, accentColor, keySize, Modifier.align(Alignment.TopCenter).padding(top = edgePad))
        DpadVisualCap("▼", down, accentColor, keySize, Modifier.align(Alignment.BottomCenter).padding(bottom = edgePad))
        DpadVisualCap("◀", left, accentColor, keySize, Modifier.align(Alignment.CenterStart).padding(start = edgePad))
        DpadVisualCap("▶", right, accentColor, keySize, Modifier.align(Alignment.CenterEnd).padding(end = edgePad))

        // Center pivot dimple
        Box(
            modifier = Modifier
                .size(sizeDp * 0.16f)
                .clip(CircleShape)
                .background(if (directionMask != 0) accentColor.copy(alpha = 0.28f) else Color(0xFF111827))
                .border(1.dp, if (directionMask != 0) accentColor else Color(0xFF374151), CircleShape)
        )
    }
}

@Composable
private fun DpadVisualCap(
    symbol: String,
    isPressed: Boolean,
    accentColor: Color,
    sizeDp: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isPressed) accentColor else Color(0xFF334155))
            .border(
                width = if (isPressed) 1.5.dp else 0.9.dp,
                color = if (isPressed) Color.White.copy(alpha = 0.9f) else Color(0xFF4B5563),
                shape = RoundedCornerShape(9.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = (sizeDp.value * 0.38f).roundToInt().coerceIn(13, 22).sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else Color(0xFFE5E7EB)
        )
    }
}

@Composable
private fun DiagonalIndicatorDot(
    isActive: Boolean,
    arrow: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (isActive) accentColor else Color(0xFF1E293B).copy(alpha = 0.6f))
            .border(
                width = if (isActive) 1.2.dp else 0.6.dp,
                color = if (isActive) Color.White else Color(0xFF475569).copy(alpha = 0.7f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = arrow,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isActive) Color.White else Color(0xFF64748B)
        )
    }
}

/**
 * Circular Analog-style Movement Joystick outputting accurate 8-way directions
 * including seamless diagonal transitions for fighting games and 3D titles.
 */
@Composable
fun CircularAnalogJoystick(
    directionMask: Int,
    accentColor: Color,
    sizeDp: Dp = 152.dp,
    alpha: Float = 1f,
    onDirectionMaskChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var knobOffset by remember { mutableStateOf(Offset.Zero) }

    val up = (directionMask and PS1InputFrame.BTN_UP) != 0
    val down = (directionMask and PS1InputFrame.BTN_DOWN) != 0
    val left = (directionMask and PS1InputFrame.BTN_LEFT) != 0
    val right = (directionMask and PS1InputFrame.BTN_RIGHT) != 0

    Box(
        modifier = modifier
            .size(sizeDp)
            .alpha(alpha)
            .onSizeChanged { boxSize = it }
            .pointerInput(sizeDp) {
                awaitEachGesture {
                    while (true) {
                        val event = awaitPointerEvent()
                        val w = boxSize.width.toFloat()
                        val h = boxSize.height.toFloat()
                        val cx = w / 2f
                        val cy = h / 2f
                        val outerR = minOf(cx, cy)
                        val maxTravel = outerR * 0.56f

                        val activePointer = event.changes.firstOrNull { it.pressed }
                        if (activePointer != null) {
                            val dx = activePointer.position.x - cx
                            val dy = activePointer.position.y - cy
                            val dist = hypot(dx, dy)
                            val scale = if (dist > maxTravel && dist > 0f) maxTravel / dist else 1f
                            knobOffset = Offset(dx * scale, dy * scale)
                            val mask = computeEightWayMask(dx, dy, outerR, deadZoneRatio = 0.16f)
                            onDirectionMaskChange(mask)
                            activePointer.consume()
                        } else {
                            knobOffset = Offset.Zero
                            onDirectionMaskChange(0)
                            break
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f

            // Outer recessed well
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF1E293B), Color(0xFF070C18)),
                    center = center,
                    radius = r
                ),
                radius = r
            )
            // Outer rim ring
            drawCircle(
                color = if (directionMask != 0) accentColor.copy(alpha = 0.85f) else Color(0xFF475569),
                radius = r - 2.dp.toPx(),
                style = Stroke(width = 2.dp.toPx())
            )
            // Inner gate guide ring (8-way visual cue)
            drawCircle(
                color = Color(0xFF334155).copy(alpha = 0.75f),
                radius = r * 0.62f,
                style = Stroke(width = 1.2.dp.toPx())
            )

            // Crosshair ticks
            val tickColor = Color(0xFF64748B).copy(alpha = 0.5f)
            drawLine(tickColor, Offset(center.x, 6.dp.toPx()), Offset(center.x, 16.dp.toPx()), 1.5.dp.toPx())
            drawLine(tickColor, Offset(center.x, size.height - 6.dp.toPx()), Offset(center.x, size.height - 16.dp.toPx()), 1.5.dp.toPx())
            drawLine(tickColor, Offset(6.dp.toPx(), center.y), Offset(16.dp.toPx(), center.y), 1.5.dp.toPx())
            drawLine(tickColor, Offset(size.width - 6.dp.toPx(), center.y), Offset(size.width - 16.dp.toPx(), center.y), 1.5.dp.toPx())

            // Glowing floating analog thumbstick knob
            val knobCenter = Offset(center.x + knobOffset.x, center.y + knobOffset.y)
            val knobR = r * 0.40f
            drawCircle(
                color = Color.Black.copy(alpha = 0.45f),
                radius = knobR + 2.dp.toPx(),
                center = Offset(knobCenter.x, knobCenter.y + 3.dp.toPx())
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = if (directionMask != 0) {
                        listOf(accentColor.copy(alpha = 0.95f), Color(0xFF1E293B))
                    } else {
                        listOf(Color(0xFF475569), Color(0xFF0F172A))
                    },
                    center = Offset(knobCenter.x - knobR * 0.25f, knobCenter.y - knobR * 0.25f),
                    radius = knobR * 1.3f
                ),
                radius = knobR,
                center = knobCenter
            )
            drawCircle(
                color = if (directionMask != 0) Color.White.copy(alpha = 0.9f) else Color(0xFF94A3B8),
                radius = knobR - 1.dp.toPx(),
                center = knobCenter,
                style = Stroke(width = 1.6.dp.toPx())
            )
            // Inner thumb grip circle
            drawCircle(
                color = Color(0xFF0B1120).copy(alpha = 0.45f),
                radius = knobR * 0.52f,
                center = knobCenter,
                style = Stroke(width = 1.2.dp.toPx())
            )
        }

        // Tiny glowing directional dots on outer edge
        val edgeOff = sizeDp * 0.04f
        if (up) Box(Modifier.align(Alignment.TopCenter).padding(top = edgeOff).size(7.dp).clip(CircleShape).background(accentColor))
        if (down) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = edgeOff).size(7.dp).clip(CircleShape).background(accentColor))
        if (left) Box(Modifier.align(Alignment.CenterStart).padding(start = edgeOff).size(7.dp).clip(CircleShape).background(accentColor))
        if (right) Box(Modifier.align(Alignment.CenterEnd).padding(end = edgeOff).size(7.dp).clip(CircleShape).background(accentColor))
    }
}

/**
 * Unified Multi-Console Virtual Controller Deck supporting:
 * - PlayStation (PS1 / PS2 / PSP / Dreamcast)
 * - Sega Genesis 6-Button (A B C / X Y Z / Mode / Start)
 * - Nintendo (SNES / GBA / NES / NDS — Y X B A / L R / Select / Start)
 * - Arcade Fight 6-Button (A B C / D E F / Coin / Start)
 * plus enlarged 8-way diagonal D-Pad & Circular Analog Joystick switcher.
 */
@Composable
fun MultiConsoleControllerDeck(
    style: EmulatorControllerStyle,
    movementMode: MovementPadMode,
    pressedBits: Map<Int, Boolean>,
    directionMask: Int,
    isGameRunning: Boolean,
    dpadScale: Float,
    actionScale: Float,
    controlsAlpha: Float = 1f,
    transparentOverlay: Boolean = false,
    onSetBit: (Int, Boolean) -> Unit,
    onDirectionMaskChange: (Int) -> Unit,
    isEditingLayout: Boolean = false,
    layoutRevision: Int = 0,
    onFinishEditing: (() -> Unit)? = null,
    onResetLayout: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
    val dpadSize = (150f * dpadScale.coerceIn(0.75f, 1.35f)).dp
    val actionPadScale = actionScale.coerceIn(0.75f, 1.35f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val containerModifier = if (transparentOverlay) {
            modifier.fillMaxWidth()
        } else {
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.verticalGradient(listOf(style.shellTop, style.shellBottom)))
                .border(1.3.dp, style.accentColor.copy(alpha = 0.45f), RoundedCornerShape(26.dp))
                .padding(horizontal = 10.dp, vertical = 12.dp)
        }

        Column(
            modifier = containerModifier,
            verticalArrangement = Arrangement.spacedBy(if (transparentOverlay) 8.dp else 10.dp)
        ) {
            if (isEditingLayout) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xEB0B1220),
                        border = BorderStroke(1.dp, style.accentColor.copy(alpha = 0.85f)),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.OpenWith, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(14.dp))
                            Text(
                                text = "اسحب كل مجموعة لمكانها المريح",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = TajawalFontFamily
                            )
                            Surface(
                                onClick = {
                                    GameControlPrefs.resetAllGroupOffsets(context, isPortrait)
                                    onResetLayout?.invoke()
                                },
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "إعادة ضبط",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFDE68A),
                                    fontFamily = TajawalFontFamily,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            if (onFinishEditing != null) {
                                Surface(
                                    onClick = onFinishEditing,
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xFF10B981)
                                ) {
                                    Text(
                                        text = "تم",
                                        fontSize = 8.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        fontFamily = TajawalFontFamily,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. TOP SHOULDER ROW (Each side is independently draggable in Edit Mode!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DraggableControlGroupBox(
                    group = GamepadGroupId.SHOULDER_LEFT,
                    isEditing = isEditingLayout,
                    isPortrait = isPortrait,
                    accentColor = style.accentColor,
                    layoutRevision = layoutRevision
                ) {
                    when (style) {
                        EmulatorControllerStyle.PLAYSTATION -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DeckShoulderKey("L2", pressedBits[PS1InputFrame.BTN_L2] == true, style.accentColor, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_L2, it) }
                                DeckShoulderKey("L1", pressedBits[PS1InputFrame.BTN_L1] == true, style.accentColor, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_L1, it) }
                            }
                        }
                        EmulatorControllerStyle.NINTENDO -> {
                            DeckShoulderKey("L", pressedBits[PS1InputFrame.BTN_L1] == true, style.accentColor, width = 70.dp, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_L1, it) }
                        }
                        EmulatorControllerStyle.SEGA -> {
                            DeckShoulderKey("MODE", pressedBits[PS1InputFrame.BTN_SELECT] == true, style.accentColor, width = 62.dp, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_SELECT, it) }
                        }
                        EmulatorControllerStyle.ARCADE -> {
                            DeckShoulderKey("COIN", pressedBits[PS1InputFrame.BTN_SELECT] == true, style.accentColor, width = 62.dp, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_SELECT, it) }
                        }
                    }
                }

                // Center brand & power LED
                if (!transparentOverlay) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = style.badgeEn,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = style.accentColor.copy(alpha = 0.9f),
                            letterSpacing = 1.1.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isGameRunning) Color(0xFF22C55E) else Color(0xFF475569))
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                DraggableControlGroupBox(
                    group = GamepadGroupId.SHOULDER_RIGHT,
                    isEditing = isEditingLayout,
                    isPortrait = isPortrait,
                    accentColor = style.accentColor,
                    layoutRevision = layoutRevision
                ) {
                    when (style) {
                        EmulatorControllerStyle.PLAYSTATION -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DeckShoulderKey("R1", pressedBits[PS1InputFrame.BTN_R1] == true, style.accentColor, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_R1, it) }
                                DeckShoulderKey("R2", pressedBits[PS1InputFrame.BTN_R2] == true, style.accentColor, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_R2, it) }
                            }
                        }
                        EmulatorControllerStyle.NINTENDO -> {
                            DeckShoulderKey("R", pressedBits[PS1InputFrame.BTN_R1] == true, style.accentColor, width = 70.dp, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_R1, it) }
                        }
                        EmulatorControllerStyle.SEGA, EmulatorControllerStyle.ARCADE -> {
                            DeckShoulderKey("START", pressedBits[PS1InputFrame.BTN_START] == true, Color(0xFF22C55E), width = 68.dp, alpha = controlsAlpha) { onSetBit(PS1InputFrame.BTN_START, it) }
                        }
                    }
                }
            }

            // 2. MAIN CONTROLS ROW: LEFT (D-Pad/Joystick) | CENTER (Start/Select) | RIGHT (Action Buttons) — ALL independently draggable!
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // LEFT: Enlarged 8-way D-Pad or Circular Analog Joystick
                DraggableControlGroupBox(
                    group = GamepadGroupId.DPAD,
                    isEditing = isEditingLayout,
                    isPortrait = isPortrait,
                    accentColor = style.accentColor,
                    layoutRevision = layoutRevision
                ) {
                    if (movementMode == MovementPadMode.DPAD) {
                        EightWayDiagonalDpad(
                            directionMask = directionMask,
                            accentColor = style.accentColor,
                            sizeDp = dpadSize,
                            alpha = controlsAlpha,
                            onDirectionMaskChange = onDirectionMaskChange
                        )
                    } else {
                        CircularAnalogJoystick(
                            directionMask = directionMask,
                            accentColor = style.accentColor,
                            sizeDp = dpadSize,
                            alpha = controlsAlpha,
                            onDirectionMaskChange = onDirectionMaskChange
                        )
                    }
                }

                // CENTER: SELECT/START (for PlayStation & Nintendo)
                if (style == EmulatorControllerStyle.PLAYSTATION || style == EmulatorControllerStyle.NINTENDO) {
                    DraggableControlGroupBox(
                        group = GamepadGroupId.MENU,
                        isEditing = isEditingLayout,
                        isPortrait = isPortrait,
                        accentColor = Color(0xFF22C55E),
                        layoutRevision = layoutRevision
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .alpha(controlsAlpha)
                        ) {
                            DeckMenuKey("SELECT", pressedBits[PS1InputFrame.BTN_SELECT] == true, style.accentColor) { onSetBit(PS1InputFrame.BTN_SELECT, it) }
                            DeckMenuKey("START", pressedBits[PS1InputFrame.BTN_START] == true, Color(0xFF22C55E), isStart = true) { onSetBit(PS1InputFrame.BTN_START, it) }
                        }
                    }
                }

                // RIGHT: Style-accurate action cluster
                DraggableControlGroupBox(
                    group = GamepadGroupId.ACTIONS,
                    isEditing = isEditingLayout,
                    isPortrait = isPortrait,
                    accentColor = style.accentColor,
                    layoutRevision = layoutRevision
                ) {
                    when (style) {
                        EmulatorControllerStyle.PLAYSTATION -> {
                            val diamondSize = (132f * actionPadScale).dp
                            val btnSize = (42f * actionPadScale).dp
                            Box(
                                modifier = Modifier.size(diamondSize).alpha(controlsAlpha),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!transparentOverlay) {
                                    Box(
                                        modifier = Modifier
                                            .size(diamondSize - 4.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF090F1D).copy(alpha = 0.72f))
                                            .border(1.dp, Color(0xFF334155), CircleShape)
                                    )
                                }
                                DeckFaceButton("△", Color(0xFF22C55E), pressedBits[PS1InputFrame.BTN_TRIANGLE] == true, btnSize, Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) { onSetBit(PS1InputFrame.BTN_TRIANGLE, it) }
                                DeckFaceButton("×", Color(0xFF3B82F6), pressedBits[PS1InputFrame.BTN_CROSS] == true, btnSize, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)) { onSetBit(PS1InputFrame.BTN_CROSS, it) }
                                DeckFaceButton("□", Color(0xFFEC4899), pressedBits[PS1InputFrame.BTN_SQUARE] == true, btnSize, Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) { onSetBit(PS1InputFrame.BTN_SQUARE, it) }
                                DeckFaceButton("○", Color(0xFFEF4444), pressedBits[PS1InputFrame.BTN_CIRCLE] == true, btnSize, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { onSetBit(PS1InputFrame.BTN_CIRCLE, it) }
                            }
                        }

                        EmulatorControllerStyle.NINTENDO -> {
                            val diamondSize = (132f * actionPadScale).dp
                            val btnSize = (42f * actionPadScale).dp
                            Box(
                                modifier = Modifier.size(diamondSize).alpha(controlsAlpha),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!transparentOverlay) {
                                    Box(
                                        modifier = Modifier
                                            .size(diamondSize - 4.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF14161F).copy(alpha = 0.78f))
                                            .border(1.dp, Color(0xFF4B5563), CircleShape)
                                    )
                                }
                                DeckFaceButton("X", Color(0xFF3B82F6), pressedBits[PS1InputFrame.BTN_TRIANGLE] == true, btnSize, Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) { onSetBit(PS1InputFrame.BTN_TRIANGLE, it) }
                                DeckFaceButton("B", Color(0xFFEAB308), pressedBits[PS1InputFrame.BTN_CROSS] == true, btnSize, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)) { onSetBit(PS1InputFrame.BTN_CROSS, it) }
                                DeckFaceButton("Y", Color(0xFF22C55E), pressedBits[PS1InputFrame.BTN_SQUARE] == true, btnSize, Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) { onSetBit(PS1InputFrame.BTN_SQUARE, it) }
                                DeckFaceButton("A", Color(0xFFEF4444), pressedBits[PS1InputFrame.BTN_CIRCLE] == true, btnSize, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { onSetBit(PS1InputFrame.BTN_CIRCLE, it) }
                            }
                        }

                        EmulatorControllerStyle.SEGA -> {
                            val smallBtn = (40f * actionPadScale).dp
                            val bigBtn = (45f * actionPadScale).dp
                            Column(
                                modifier = Modifier.alpha(controlsAlpha),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DeckFaceButton("X", Color(0xFF94A3B8), pressedBits[PS1InputFrame.BTN_L1] == true, smallBtn, modifier = Modifier.offset(y = 6.dp)) { onSetBit(PS1InputFrame.BTN_L1, it) }
                                    DeckFaceButton("Y", Color(0xFF38BDF8), pressedBits[PS1InputFrame.BTN_TRIANGLE] == true, smallBtn) { onSetBit(PS1InputFrame.BTN_TRIANGLE, it) }
                                    DeckFaceButton("Z", Color(0xFF818CF8), pressedBits[PS1InputFrame.BTN_R1] == true, smallBtn, modifier = Modifier.offset(y = (-4).dp)) { onSetBit(PS1InputFrame.BTN_R1, it) }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DeckFaceButton("A", Color(0xFF06B6D4), pressedBits[PS1InputFrame.BTN_SQUARE] == true, bigBtn, modifier = Modifier.offset(y = 6.dp)) { onSetBit(PS1InputFrame.BTN_SQUARE, it) }
                                    DeckFaceButton("B", Color(0xFF0EA5E9), pressedBits[PS1InputFrame.BTN_CROSS] == true, bigBtn) { onSetBit(PS1InputFrame.BTN_CROSS, it) }
                                    DeckFaceButton("C", Color(0xFF22D3EE), pressedBits[PS1InputFrame.BTN_CIRCLE] == true, bigBtn, modifier = Modifier.offset(y = (-4).dp)) { onSetBit(PS1InputFrame.BTN_CIRCLE, it) }
                                }
                            }
                        }

                        EmulatorControllerStyle.ARCADE -> {
                            val btnSize = (43f * actionPadScale).dp
                            Column(
                                modifier = Modifier.alpha(controlsAlpha),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    DeckFaceButton("D", Color(0xFF38BDF8), pressedBits[PS1InputFrame.BTN_TRIANGLE] == true, btnSize) { onSetBit(PS1InputFrame.BTN_TRIANGLE, it) }
                                    DeckFaceButton("E", Color(0xFFA855F7), pressedBits[PS1InputFrame.BTN_L1] == true, btnSize) { onSetBit(PS1InputFrame.BTN_L1, it) }
                                    DeckFaceButton("F", Color(0xFFF43F5E), pressedBits[PS1InputFrame.BTN_R1] == true, btnSize) { onSetBit(PS1InputFrame.BTN_R1, it) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    DeckFaceButton("A", Color(0xFFF59E0B), pressedBits[PS1InputFrame.BTN_SQUARE] == true, btnSize) { onSetBit(PS1InputFrame.BTN_SQUARE, it) }
                                    DeckFaceButton("B", Color(0xFF10B981), pressedBits[PS1InputFrame.BTN_CROSS] == true, btnSize) { onSetBit(PS1InputFrame.BTN_CROSS, it) }
                                    DeckFaceButton("C", Color(0xFFEF4444), pressedBits[PS1InputFrame.BTN_CIRCLE] == true, btnSize) { onSetBit(PS1InputFrame.BTN_CIRCLE, it) }
                                }
                            }
                        }
                    }
                }
            }

            if (!transparentOverlay) {
                val hint = if (movementMode == MovementPadMode.DPAD) {
                    "يدعم اللمس المتعدد والدمج المائل (↖ ↗ ↙ ↘) لحركات القتال مثل مورتال كومبات"
                } else {
                    "عصا حركة دائرية 8 اتجاهات سلسة • بدّل إلى الأسهم بأي وقت من الأعلى"
                }
                Text(
                    text = hint,
                    fontSize = 9.5.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF94A3B8),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun DeckShoulderKey(
    label: String,
    isPressed: Boolean,
    accentColor: Color,
    width: Dp = 56.dp,
    alpha: Float = 1f,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(31.dp)
            .alpha(alpha)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isPressed) accentColor else Color(0xFF1F2937).copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                color = if (isPressed) Color.White.copy(alpha = 0.85f) else Color(0xFF475569),
                shape = RoundedCornerShape(10.dp)
            )
            .pointerInput(label) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else Color(0xFFE2E8F0),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DeckMenuKey(
    label: String,
    isPressed: Boolean,
    accentColor: Color,
    isStart: Boolean = false,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .width(50.dp)
            .height(23.dp)
            .clip(RoundedCornerShape(if (isStart) 7.dp else 11.dp))
            .background(if (isPressed) accentColor else Color(0xFF334155).copy(alpha = 0.9f))
            .border(
                width = 1.dp,
                color = if (isPressed) Color.White.copy(alpha = 0.9f) else Color(0xFF64748B),
                shape = RoundedCornerShape(if (isStart) 7.dp else 11.dp)
            )
            .pointerInput(label) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 8.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else Color(0xFFE2E8F0)
        )
    }
}

@Composable
private fun DeckFaceButton(
    symbol: String,
    accentColor: Color,
    isPressed: Boolean,
    sizeDp: Dp,
    modifier: Modifier = Modifier,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(if (isPressed) accentColor else Color(0xFF1A2234).copy(alpha = 0.9f))
            .border(
                width = if (isPressed) 2.2.dp else 1.6.dp,
                color = if (isPressed) Color.White else accentColor.copy(alpha = 0.9f),
                shape = CircleShape
            )
            .pointerInput(symbol) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = (sizeDp.value * 0.42f).roundToInt().coerceIn(14, 21).sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else accentColor
        )
    }
}

/**
 * Helper to merge non-directional button bits with 8-way directional mask cleanly.
 */
fun mergePadMask(buttonsMap: Map<Int, Boolean>, directionMask: Int): Int {
    var mask = directionMask and DIR_MASK_ALL
    buttonsMap.forEach { (bit, isDown) ->
        if (isDown && (bit and DIR_MASK_ALL) == 0) {
            mask = mask or bit
        }
    }
    return mask
}

@Composable
fun NdsQuickToolsBar(
    layoutMode: Int,
    micBlowing: Boolean,
    lidClosed: Boolean,
    isDark: Boolean,
    compact: Boolean = false,
    onCycleLayout: () -> Unit,
    onSwapScreens: () -> Unit,
    onMicBlowChange: (Boolean) -> Unit,
    onToggleLid: () -> Unit,
    modifier: Modifier = Modifier
) {
    val curLayout = NdsScreenLayout.fromCode(layoutMode)
    val accent = Color(0xFF0284C7)
    val bgIdle = if (compact) Color(0xFF0F172A).copy(alpha = 0.78f) else (if (isDark) DarkSurface else Color.White)
    val borderIdle = if (compact) Color.White.copy(alpha = 0.22f) else (if (isDark) DarkBorder else Color(0xFFBAE6FD))
    val textIdle = if (compact) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A))
    val barHeight = if (compact) 28.dp else 30.dp
    val fontSize = if (compact) 9.sp else 9.5.sp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onCycleLayout,
            shape = RoundedCornerShape(10.dp),
            color = bgIdle,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
            modifier = Modifier.height(barHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                Text(
                    text = curLayout.shortAr,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textIdle,
                    maxLines = 1
                )
            }
        }
        Surface(
            onClick = onSwapScreens,
            shape = RoundedCornerShape(10.dp),
            color = bgIdle,
            border = BorderStroke(1.dp, borderIdle),
            modifier = Modifier.height(barHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Default.Sync, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                Text(
                    text = "تبديل",
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textIdle,
                    maxLines = 1
                )
            }
        }
        Box(
            modifier = Modifier
                .height(barHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(if (micBlowing) Color(0xFF0EA5E9) else bgIdle)
                .border(1.dp, if (micBlowing) Color.White else borderIdle, RoundedCornerShape(10.dp))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitFirstDown(requireUnconsumed = false)
                            onMicBlowChange(true)
                            try {
                                waitForUpOrCancellation()
                            } finally {
                                onMicBlowChange(false)
                            }
                        }
                    }
                }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = null,
                    tint = if (micBlowing) Color.White else accent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (micBlowing) "نفخ!" else "مايك",
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (micBlowing) Color.White else textIdle,
                    maxLines = 1
                )
            }
        }
        Surface(
            onClick = onToggleLid,
            shape = RoundedCornerShape(10.dp),
            color = if (lidClosed) Color(0xFFD97706).copy(alpha = 0.25f) else bgIdle,
            border = BorderStroke(1.dp, if (lidClosed) Color(0xFFD97706) else borderIdle),
            modifier = Modifier.height(barHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = if (lidClosed) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = null,
                    tint = if (lidClosed) Color(0xFFF59E0B) else accent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (lidClosed) "الغطاء مغلق" else "الغطاء",
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (lidClosed) Color(0xFFF59E0B) else textIdle,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun NdsAdvancedSettingsSection(
    ndsLayoutMode: Int,
    ndsScreenGap: Int,
    ndsConsoleMode: Int,
    hasExternalBios: Boolean,
    hasDsiBios: Boolean,
    isDark: Boolean,
    onLayoutModeChange: (Int) -> Unit,
    onScreenGapChange: (Int) -> Unit,
    onConsoleModeChange: (Int) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(0xFF0284C7)
    val titleColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val subColor = if (isDark) DarkTextSecondary else Color(0xFF64748B)
    val chipBgIdle = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)
    val chipBorderIdle = if (isDark) DarkBorder else Color(0xFFCBD5E1)
    val chipTextIdle = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.SportsEsports, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                Text(
                    text = "إعدادات Nintendo DS / DSi (melonDS)",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = titleColor
                )
            }
            Text(
                text = "افتراضي",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = accent,
                modifier = Modifier.clickable { onResetDefaults() }.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Text(
            text = "وضع الجهاز (الافتراضي DS • يتطلب DSi ملفات bios/nand إضافية)",
            fontSize = 9.5.sp,
            fontFamily = TajawalFontFamily,
            color = subColor
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "DS (مدمج جاهز)", 1 to (if (hasDsiBios) "DSi (جاهز)" else "DSi (BIOS اختياري)")).forEach { (code, label) ->
                val active = ndsConsoleMode == code
                Surface(
                    onClick = { onConsoleModeChange(code) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) accent else chipBgIdle,
                    border = BorderStroke(1.dp, if (active) accent else chipBorderIdle),
                    modifier = Modifier.weight(1f).height(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (active) Color.White else chipTextIdle, maxLines = 1)
                    }
                }
            }
        }

        Text(
            text = "تخطيط الشاشتين (اللمس يعمل مباشرة على الشاشة السفلية)",
            fontSize = 9.5.sp,
            fontFamily = TajawalFontFamily,
            color = subColor
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            NdsScreenLayout.entries.forEach { layout ->
                val active = ndsLayoutMode == layout.code
                Surface(
                    onClick = { onLayoutModeChange(layout.code) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) accent else chipBgIdle,
                    border = BorderStroke(1.dp, if (active) accent else chipBorderIdle),
                    modifier = Modifier.height(28.dp)
                ) {
                    Box(modifier = Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                        Text(layout.shortAr, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (active) Color.White else chipTextIdle, maxLines = 1)
                    }
                }
            }
        }

        Text(
            text = "الفجوة بين الشاشتين (Screen Gap)",
            fontSize = 9.5.sp,
            fontFamily = TajawalFontFamily,
            color = subColor
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(0, 16, 32, 64, 90).forEach { gap ->
                val active = ndsScreenGap == gap
                Surface(
                    onClick = { onScreenGapChange(gap) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) accent else chipBgIdle,
                    border = BorderStroke(1.dp, if (active) accent else chipBorderIdle),
                    modifier = Modifier.weight(1f).height(27.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("${gap}px", fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (active) Color.White else chipTextIdle, maxLines = 1)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(9.dp),
            color = if (isDark) Color(0xFF0C2D48) else Color(0xFFF0F9FF),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (hasExternalBios) {
                    "حالة NDS BIOS: مفعّل BIOS خارجي (bios7/bios9/firmware) • المحرك الاحتياطي DeSmuME جاهز تلقائياً."
                } else {
                    "حالة NDS BIOS: يعمل بـ FreeBIOS/HLE المدمج فوراً بدون أي ملفات خارجية • يمكنك رفع nds_bios_pack.zip اختيارياً لأعلى توافق."
                },
                fontSize = 9.5.sp,
                fontFamily = TajawalFontFamily,
                color = if (isDark) Color(0xFFBAE6FD) else Color(0xFF0369A1),
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }
    }
}
