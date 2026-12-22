package com.almahala.netplay.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen Blue Glass background with silky flowing sky waves at the top and bottom.
 * Falls back cleanly to the standard theme background color when Blue Glass is not active.
 */
@Composable
fun BlueGlassWaveBackground(
    modifier: Modifier = Modifier,
    showTopWaves: Boolean = true,
    showBottomWaves: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = appTokens()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
    ) {
        if (tokens.isBlueGlass) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Soft airy sky-tinted alabaster gradient (lightened for eye comfort)
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0xFFE7F2FF),
                            0.22f to Color(0xFFF3F8FF),
                            0.55f to Color(0xFFF9FBFF),
                            0.84f to Color(0xFFF4F8FF),
                            1.0f to Color(0xFFE9F3FF)
                        )
                    )
                )

                if (showTopWaves) {
                    // Gentle ambient upper-left sky glow
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF66B5FF).copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(w * 0.10f, h * 0.04f),
                            radius = w * 0.85f
                        ),
                        radius = w * 0.85f,
                        center = Offset(w * 0.10f, h * 0.04f)
                    )

                    // Sweeping top translucent blue wave 1 (softer opacity)
                    val wave1 = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(w, 0f)
                        lineTo(w, h * 0.075f)
                        cubicTo(
                            w * 0.72f, h * 0.02f,
                            w * 0.44f, h * 0.155f,
                            0f, h * 0.115f
                        )
                        close()
                    }
                    drawPath(
                        path = wave1,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF4CA0FF).copy(alpha = 0.24f),
                                Color(0xFF83CAFF).copy(alpha = 0.13f),
                                Color(0xFFFFFFFF).copy(alpha = 0.08f)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(w, h * 0.13f)
                        )
                    )

                    // Delicate glossy white ribbon wave across top
                    val wave2 = Path().apply {
                        moveTo(0f, h * 0.078f)
                        cubicTo(
                            w * 0.28f, h * 0.015f,
                            w * 0.56f, h * 0.13f,
                            w, h * 0.045f
                        )
                        lineTo(w, h * 0.068f)
                        cubicTo(
                            w * 0.55f, h * 0.152f,
                            w * 0.28f, h * 0.04f,
                            0f, h * 0.105f
                        )
                        close()
                    }
                    drawPath(
                        path = wave2,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.48f),
                                Color(0xFFB3DAFF).copy(alpha = 0.20f),
                                Color.White.copy(alpha = 0.42f)
                            )
                        )
                    )

                    // Soft upper-right orbital halo behind the hero badge
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF7BC7FF).copy(alpha = 0.16f), Color.Transparent),
                            center = Offset(w * 0.86f, h * 0.09f),
                            radius = w * 0.42f
                        ),
                        radius = w * 0.42f,
                        center = Offset(w * 0.86f, h * 0.09f)
                    )
                }

                if (showBottomWaves) {
                    val bWave = Path().apply {
                        moveTo(0f, h * 0.90f)
                        cubicTo(
                            w * 0.28f, h * 0.84f,
                            w * 0.68f, h * 0.945f,
                            w, h * 0.875f
                        )
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(
                        path = bWave,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF77C4FF).copy(alpha = 0.20f),
                                Color(0xFF3A92FF).copy(alpha = 0.14f)
                            ),
                            start = Offset(0f, h * 0.87f),
                            end = Offset(w, h)
                        )
                    )
                    val bWave2 = Path().apply {
                        moveTo(0f, h * 0.94f)
                        cubicTo(
                            w * 0.35f, h * 0.985f,
                            w * 0.72f, h * 0.90f,
                            w, h * 0.945f
                        )
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(
                        path = bWave2,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF0878F9).copy(alpha = 0.10f),
                                Color(0xFF66C2FF).copy(alpha = 0.16f),
                                Color(0xFF0878F9).copy(alpha = 0.10f)
                            )
                        )
                    )
                }
            }
        }
        content()
    }
}

/**
 * Translucent glass card with luminous blue hairline border, inner top sheen,
 * and optional sweeping bottom-corner wave accent matching the reference design.
 */
@Composable
fun BlueGlassSurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    elevation: Dp = 8.dp,
    showCornerWave: Boolean = false,
    accentBorder: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = appTokens()
    val shape = RoundedCornerShape(cornerRadius)
    val cardBorderBrush = when {
        tokens.isBlueGlass && accentBorder -> Brush.linearGradient(
            listOf(Color(0xFF55B7FF), Color(0xFF0878F9).copy(alpha = 0.7f), Color(0xFFBFD9FC))
        )
        tokens.isBlueGlass -> Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.96f),
                Color(0xFF8CC5FF).copy(alpha = 0.65f),
                Color(0xFF5BA7FF).copy(alpha = 0.45f)
            )
        )
        else -> Brush.linearGradient(
            listOf(
                if (accentBorder) tokens.primary.copy(alpha = 0.5f) else tokens.border,
                if (accentBorder) tokens.primary.copy(alpha = 0.35f) else tokens.border
            )
        )
    }

    val cardModifier = modifier
        .shadow(
            elevation = if (tokens.isBlueGlass) elevation else 2.dp,
            shape = shape,
            ambientColor = if (tokens.isBlueGlass) Color(0xFF0878F9).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.12f),
            spotColor = if (tokens.isBlueGlass) Color(0xFF0878F9).copy(alpha = 0.26f) else Color.Black.copy(alpha = 0.14f)
        )
        .clip(shape)
        .background(
            if (tokens.isBlueGlass) {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xF0FFFFFF),
                        Color(0xE0F4F9FF),
                        Color(0xD6E7F2FF)
                    )
                )
            } else {
                Brush.linearGradient(listOf(tokens.surface, tokens.surface))
            }
        )
        .border(width = if (tokens.isBlueGlass) 1.35.dp else 1.dp, brush = cardBorderBrush, shape = shape)
        .then(
            if (onClick != null) {
                Modifier.clickable(onClick = onClick)
            } else {
                Modifier
            }
        )

    Box(modifier = cardModifier) {
        if (tokens.isBlueGlass && showCornerWave) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                // Soft diagonal flowing wave sweeping across the outer/start side like the reference cards
                val p1 = Path().apply {
                    moveTo(0f, h * 0.62f)
                    cubicTo(w * 0.16f, h * 0.72f, w * 0.26f, h * 0.90f, w * 0.42f, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = p1,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF4CA8FF).copy(alpha = 0.34f),
                            Color(0xFF0878F9).copy(alpha = 0.22f)
                        ),
                        start = Offset(0f, h * 0.62f),
                        end = Offset(w * 0.35f, h)
                    )
                )
                val p2 = Path().apply {
                    moveTo(0f, h * 0.38f)
                    cubicTo(w * 0.08f, h * 0.48f, w * 0.14f, h * 0.72f, w * 0.26f, h)
                    lineTo(w * 0.14f, h)
                    cubicTo(w * 0.05f, h * 0.80f, 0f, h * 0.60f, 0f, h * 0.48f)
                    close()
                }
                drawPath(
                    path = p2,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF77C4FF).copy(alpha = 0.24f),
                            Color(0xFF0878F9).copy(alpha = 0.30f)
                        )
                    )
                )
                // Bottom-end glossy sheen arc
                val p3 = Path().apply {
                    moveTo(w * 0.56f, h)
                    cubicTo(w * 0.74f, h * 0.91f, w * 0.88f, h * 0.90f, w, h * 0.78f)
                    lineTo(w, h)
                    close()
                }
                drawPath(
                    path = p3,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF55B7FF).copy(alpha = 0.24f),
                            Color(0xFF0878F9).copy(alpha = 0.18f)
                        )
                    )
                )
            }
        }
        content()
    }
}

/**
 * Glossy 3D hexagonal blue stacked-layers icon matching the top-right badge in the reference image.
 */
@Composable
fun BlueGlassHeroLayersBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f

            fun hexPath(radius: Float): Path {
                return Path().apply {
                    for (i in 0 until 6) {
                        val angle = (60 * i - 90) * PI / 180.0
                        val x = cx + radius * cos(angle).toFloat()
                        val y = cy + radius * sin(angle).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
            }

            // Ambient outer blue glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF0878F9).copy(alpha = 0.36f), Color.Transparent),
                    center = Offset(cx, cy + 4f),
                    radius = w * 0.54f
                ),
                radius = w * 0.54f,
                center = Offset(cx, cy + 4f)
            )

            // Outer translucent crystal hex frame
            drawPath(
                path = hexPath(w * 0.45f),
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFDCEEFF), Color(0xFF88C8FF), Color(0xFF3E9AFF))
                )
            )
            drawPath(
                path = hexPath(w * 0.45f),
                color = Color.White.copy(alpha = 0.85f),
                style = Stroke(width = 2.4f)
            )

            // Inner rich blue glossy hex core
            drawPath(
                path = hexPath(w * 0.385f),
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF55B7FF), Color(0xFF0878F9), Color(0xFF0541B0)),
                    start = Offset(cx, cy - w * 0.4f),
                    end = Offset(cx, cy + w * 0.4f)
                )
            )

            // 3 stacked white diamond layers
            fun diamondLayer(offsetY: Float, alpha: Float) {
                val dw = w * 0.23f
                val dh = w * 0.115f
                val path = Path().apply {
                    moveTo(cx, cy + offsetY - dh)
                    lineTo(cx + dw, cy + offsetY)
                    lineTo(cx, cy + offsetY + dh)
                    lineTo(cx - dw, cy + offsetY)
                    close()
                }
                drawPath(path = path, color = Color.White.copy(alpha = alpha))
            }
            diamondLayer(offsetY = h * 0.105f, alpha = 0.72f)
            diamondLayer(offsetY = h * 0.020f, alpha = 0.86f)
            diamondLayer(offsetY = -h * 0.065f, alpha = 1.0f)
        }
    }
}

/**
 * Glossy 3D hexagonal blue badge with a customizable center icon (used in Settings header).
 */
@Composable
fun BlueGlassHexIconBadge(
    icon: ImageVector = Icons.Default.Settings,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier
) {
    val tokens = appTokens()
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f

            fun hexPath(radius: Float): Path {
                return Path().apply {
                    for (i in 0 until 6) {
                        val angle = (60 * i - 90) * PI / 180.0
                        val x = cx + radius * cos(angle).toFloat()
                        val y = cy + radius * sin(angle).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(tokens.primary.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(cx, cy + 3f),
                    radius = w * 0.54f
                ),
                radius = w * 0.54f,
                center = Offset(cx, cy + 3f)
            )
            drawPath(
                path = hexPath(w * 0.45f),
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFE3F1FF), tokens.primaryLight.copy(alpha = 0.65f), tokens.primary.copy(alpha = 0.5f))
                )
            )
            drawPath(
                path = hexPath(w * 0.45f),
                color = Color.White.copy(alpha = 0.88f),
                style = Stroke(width = 2.0f)
            )
            drawPath(
                path = hexPath(w * 0.385f),
                brush = Brush.linearGradient(
                    colors = listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark),
                    start = Offset(cx, cy - w * 0.4f),
                    end = Offset(cx, cy + w * 0.4f)
                )
            )
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.40f)
        )
    }
}

/**
 * Reusable Blue Glass section header with vertical accent bar, icon, bold title, and diagonal slashes.
 */
@Composable
fun BlueGlassSectionHeader(
    title: String,
    icon: ImageVector,
    showSlashes: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tokens = appTokens()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(18.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(tokens.primaryLight, tokens.primaryDark)))
        )
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tokens.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = TajawalFontFamily,
            color = tokens.textPrimary
        )
        if (showSlashes) {
            Spacer(modifier = Modifier.width(8.dp))
            Canvas(modifier = Modifier.size(width = 28.dp, height = 14.dp)) {
                val c1 = tokens.primary.copy(alpha = 0.65f)
                val c2 = tokens.primaryLight.copy(alpha = 0.55f)
                drawLine(c1, Offset(6f, this.size.height), Offset(15f, 2f), strokeWidth = 2.4f, cap = StrokeCap.Round)
                drawLine(c2, Offset(15f, this.size.height), Offset(24f, 2f), strokeWidth = 2.2f, cap = StrokeCap.Round)
                drawLine(c1.copy(alpha = 0.38f), Offset(24f, this.size.height), Offset(33f, 2f), strokeWidth = 2.0f, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * Luminous circular blue play/enter button matching the action button on every card in the reference design.
 */
@Composable
fun BlueGlassPlayOrbButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp
) {
    val tokens = appTokens()
    Box(
        modifier = modifier
            .size(size + 8.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        // Outer luminous glass halo
        Box(
            modifier = Modifier
                .size(size + 6.dp)
                .clip(CircleShape)
                .background(
                    if (tokens.isBlueGlass) {
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF66BFFF).copy(alpha = 0.42f), Color(0xFFFFFFFF).copy(alpha = 0.70f))
                        )
                    } else {
                        Brush.radialGradient(
                            colors = listOf(tokens.primary.copy(alpha = 0.20f), Color.Transparent)
                        )
                    }
                )
                .border(
                    width = 1.2.dp,
                    color = if (tokens.isBlueGlass) Color.White.copy(alpha = 0.92f) else tokens.primary.copy(alpha = 0.25f),
                    shape = CircleShape
                )
        )
        // Inner glossy blue sphere
        Box(
            modifier = Modifier
                .size(size - 2.dp)
                .shadow(
                    elevation = if (tokens.isBlueGlass) 8.dp else 3.dp,
                    shape = CircleShape,
                    ambientColor = tokens.primary.copy(alpha = 0.45f),
                    spotColor = tokens.primary.copy(alpha = 0.50f)
                )
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF60BCFF),
                            tokens.primary,
                            tokens.primaryDark
                        )
                    )
                )
                .border(1.5.dp, Color.White.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "دخول",
                tint = Color.White,
                modifier = Modifier.size(size * 0.50f)
            )
        }
    }
}

/**
 * Bespoke offline-ready Compose artwork thumbnails for the 4 main room types.
 * Zero external URL failures on weak devices or slow networks.
 */
@Composable
fun RoomCategoryThumbnail(
    type: RoomType,
    isLive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .size(width = 96.dp, height = 98.dp)
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = Color(0xFF0645B5).copy(alpha = 0.28f),
                spotColor = Color(0xFF0645B5).copy(alpha = 0.28f)
            )
            .clip(shape)
            .border(1.2.dp, Color.White.copy(alpha = 0.75f), shape)
    ) {
        when (type) {
            RoomType.YOUTUBE -> YouTubeThumbArt(isLive = isLive)
            RoomType.MOVIES_SERIES -> MoviesThumbArt()
            RoomType.TV_CHANNELS -> TvThumbArt()
            RoomType.M3U_ADMIN -> M3uThumbArt()
            RoomType.PS1_GAMES -> Ps1ThumbArt()
        }
    }
}

@Composable
private fun YouTubeThumbArt(isLive: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF3A070A), Color(0xFF150406), Color(0xFF050204)),
                    center = Offset(0.5f, 0.55f),
                    radius = 220f
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Reflective crimson floor glow
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFF1F2D).copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.88f),
                    radius = w * 0.48f
                ),
                topLeft = Offset(w * 0.05f, h * 0.72f),
                size = Size(w * 0.9f, h * 0.30f)
            )

            // Glossy 3D red YouTube emblem body
            val bw = w * 0.66f
            val bh = h * 0.46f
            val bx = (w - bw) / 2f
            val by = h * 0.35f
            // Side bevel shadow
            drawRoundRect(
                color = Color(0xFF8C0612),
                topLeft = Offset(bx + 2f, by + 5f),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
            )
            // Front red glossy plate
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFF4655), Color(0xFFE60019), Color(0xFFA90012)),
                    start = Offset(bx, by),
                    end = Offset(bx, by + bh)
                ),
                topLeft = Offset(bx, by),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(13.dp.toPx(), 13.dp.toPx())
            )
            // White highlight sheen
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.38f), Color.Transparent)
                ),
                topLeft = Offset(bx + 4f, by + 3f),
                size = Size(bw - 8f, bh * 0.42f),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
            )

            // Crisp white play triangle
            val tri = Path().apply {
                moveTo(w * 0.43f, by + bh * 0.28f)
                lineTo(w * 0.43f, by + bh * 0.72f)
                lineTo(w * 0.63f, by + bh * 0.50f)
                close()
            }
            drawPath(path = tri, color = Color.White)
        }

        if (isLive) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFFE11D2D),
                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.WifiTethering,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(10.dp)
                    )
                    Text(
                        text = "بث مباشر",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun MoviesThumbArt() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        // Warm cinematic backdrop
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0A1D3D), Color(0xFF1F2B47), Color(0xFF4A2511)),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            )
        )
        // Warm projector spotlight glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFC166).copy(alpha = 0.48f), Color.Transparent),
                center = Offset(w * 0.78f, h * 0.30f),
                radius = w * 0.55f
            ),
            radius = w * 0.55f,
            center = Offset(w * 0.78f, h * 0.30f)
        )

        // Clapperboard body
        val cx = w * 0.25f
        val cy = h * 0.33f
        val cw = w * 0.54f
        val ch = h * 0.42f
        drawRoundRect(
            color = Color(0xFF151926),
            topLeft = Offset(cx, cy),
            size = Size(cw, ch),
            cornerRadius = CornerRadius(6f, 6f)
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.55f),
            topLeft = Offset(cx, cy),
            size = Size(cw, ch),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 1.6f)
        )
        // Subtle white clap lines
        drawLine(Color.White.copy(alpha = 0.5f), Offset(cx + 8f, cy + ch * 0.40f), Offset(cx + cw - 8f, cy + ch * 0.40f), 1.5f)
        drawLine(Color.White.copy(alpha = 0.35f), Offset(cx + 8f, cy + ch * 0.65f), Offset(cx + cw - 18f, cy + ch * 0.65f), 1.5f)

        // Angled striped top clapper stick
        rotate(degrees = -16f, pivot = Offset(cx, cy)) {
            drawRoundRect(
                color = Color(0xFFE5EAF2),
                topLeft = Offset(cx - 2f, cy - h * 0.14f),
                size = Size(cw + 4f, h * 0.12f),
                cornerRadius = CornerRadius(4f, 4f)
            )
            for (i in 0 until 4) {
                val sx = cx + i * (cw * 0.25f) + 4f
                val stripe = Path().apply {
                    moveTo(sx, cy - h * 0.14f)
                    lineTo(sx + cw * 0.12f, cy - h * 0.14f)
                    lineTo(sx + cw * 0.06f, cy - h * 0.02f)
                    lineTo(sx - cw * 0.06f, cy - h * 0.02f)
                    close()
                }
                drawPath(stripe, color = Color(0xFF101828))
            }
        }

        // Film reel (right bottom)
        val rx = w * 0.72f
        val ry = h * 0.72f
        val rr = w * 0.21f
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFFE2E8F0), Color(0xFF64748B))),
            radius = rr,
            center = Offset(rx, ry)
        )
        drawCircle(color = Color(0xFF1E293B), radius = rr * 0.34f, center = Offset(rx, ry))
        for (i in 0 until 5) {
            val ang = (i * 72.0) * PI / 180.0
            drawCircle(
                color = Color(0xFF1E293B),
                radius = rr * 0.18f,
                center = Offset(rx + (rr * 0.62f * cos(ang)).toFloat(), ry + (rr * 0.62f * sin(ang)).toFloat())
            )
        }

        // Striped Popcorn Bucket (left bottom)
        val bucket = Path().apply {
            moveTo(w * 0.12f, h * 0.62f)
            lineTo(w * 0.44f, h * 0.62f)
            lineTo(w * 0.39f, h * 0.94f)
            lineTo(w * 0.17f, h * 0.94f)
            close()
        }
        drawPath(bucket, color = Color.White)
        for (s in 0..2) {
            val tx = w * (0.15f + s * 0.10f)
            val bx = w * (0.19f + s * 0.08f)
            val stripe = Path().apply {
                moveTo(tx, h * 0.62f)
                lineTo(tx + w * 0.045f, h * 0.62f)
                lineTo(bx + w * 0.04f, h * 0.94f)
                lineTo(bx, h * 0.94f)
                close()
            }
            drawPath(stripe, color = Color(0xFFDC2626))
        }
        // Popcorn puffs
        listOf(
            Triple(0.18f, 0.59f, 0.075f),
            Triple(0.28f, 0.56f, 0.085f),
            Triple(0.37f, 0.59f, 0.07f),
            Triple(0.24f, 0.61f, 0.065f),
            Triple(0.33f, 0.61f, 0.065f)
        ).forEach { (px, py, pr) ->
            drawCircle(color = Color(0xFFFFE599), radius = w * pr, center = Offset(w * px, h * py))
            drawCircle(color = Color(0xFFFFFBEB), radius = w * pr * 0.6f, center = Offset(w * px - 1f, h * py - 1f))
        }
    }
}

@Composable
private fun TvThumbArt() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        // Cosmic deep-blue background
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF030B1E), Color(0xFF082254), Color(0xFF0F4DA8))
            )
        )
        // Stars
        listOf(
            0.14f to 0.14f, 0.30f to 0.10f, 0.72f to 0.12f, 0.86f to 0.22f,
            0.18f to 0.28f, 0.62f to 0.19f, 0.82f to 0.10f
        ).forEach { (sx, sy) ->
            drawCircle(color = Color.White.copy(alpha = 0.75f), radius = 1.6f, center = Offset(w * sx, h * sy))
        }

        // TV Bezel Frame
        val tx = w * 0.08f
        val ty = h * 0.18f
        val tw = w * 0.84f
        val th = h * 0.56f
        drawRoundRect(
            color = Color(0xFF0B1120),
            topLeft = Offset(tx, ty),
            size = Size(tw, th),
            cornerRadius = CornerRadius(10f, 10f)
        )
        // Glowing screen content
        val sx = tx + 5f
        val sy = ty + 5f
        val sw = tw - 10f
        val sh = th - 10f
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF051332), Color(0xFF0C3478), Color(0xFF38BDF8))
            ),
            topLeft = Offset(sx, sy),
            size = Size(sw, sh),
            cornerRadius = CornerRadius(6f, 6f)
        )
        // Glowing Earth horizon arc inside screen
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF7DD3FC), Color(0xFF0878F9), Color(0xFF062C7A)),
                center = Offset(sx + sw * 0.75f, sy + sh * 1.15f),
                radius = sw * 0.85f
            ),
            topLeft = Offset(sx - sw * 0.15f, sy + sh * 0.56f),
            size = Size(sw * 1.3f, sh * 1.1f)
        )
        // Crisp atmospheric white rim
        drawArc(
            color = Color.White.copy(alpha = 0.85f),
            startAngle = 195f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(sx + sw * 0.02f, sy + sh * 0.55f),
            size = Size(sw * 1.1f, sh * 0.9f),
            style = Stroke(width = 2.4f)
        )

        // Satellite Dish on screen
        val dx = sx + sw * 0.36f
        val dy = sy + sh * 0.45f
        drawArc(
            brush = Brush.linearGradient(listOf(Color.White, Color(0xFFCBD5E1), Color(0xFF64748B))),
            startAngle = 110f,
            sweepAngle = 185f,
            useCenter = true,
            topLeft = Offset(dx - sw * 0.24f, dy - sh * 0.32f),
            size = Size(sw * 0.48f, sh * 0.64f)
        )
        // Dish feed arm + receiver
        drawLine(Color.White, Offset(dx - 2f, dy - 2f), Offset(dx + sw * 0.16f, dy - sh * 0.18f), 2.2f)
        drawCircle(color = Color(0xFF38BDF8), radius = 4f, center = Offset(dx + sw * 0.16f, dy - sh * 0.18f))
        // Dish stand
        drawLine(Color(0xFFCBD5E1), Offset(dx - sw * 0.04f, dy + sh * 0.25f), Offset(dx - sw * 0.04f, sy + sh - 2f), 3.2f)

        // TV stand
        drawRect(color = Color(0xFF1E293B), topLeft = Offset(w * 0.42f, ty + th), size = Size(w * 0.16f, h * 0.10f))
        drawRoundRect(
            color = Color(0xFF334155),
            topLeft = Offset(w * 0.28f, ty + th + h * 0.09f),
            size = Size(w * 0.44f, h * 0.05f),
            cornerRadius = CornerRadius(4f, 4f)
        )
        // Screen outer glow border
        drawRoundRect(
            color = Color(0xFF60A5FA).copy(alpha = 0.7f),
            topLeft = Offset(tx, ty),
            size = Size(tw, th),
            cornerRadius = CornerRadius(10f, 10f),
            style = Stroke(width = 1.6f)
        )
    }
}

@Composable
private fun M3uThumbArt() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0A388F), Color(0xFF03112E), Color(0xFF020817)),
                    center = Offset(0.5f, 0.5f),
                    radius = 220f
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Glowing neon blue pedestal rings
            drawOval(
                color = Color(0xFF38BDF8).copy(alpha = 0.48f),
                topLeft = Offset(w * 0.08f, h * 0.74f),
                size = Size(w * 0.84f, h * 0.20f),
                style = Stroke(width = 2.6f)
            )
            drawOval(
                color = Color(0xFF0878F9).copy(alpha = 0.65f),
                topLeft = Offset(w * 0.18f, h * 0.78f),
                size = Size(w * 0.64f, h * 0.13f),
                style = Stroke(width = 2.0f)
            )

            // Beveled translucent blue document card
            val dw = w * 0.54f
            val dh = h * 0.64f
            val left = (w - dw) / 2f
            val top = h * 0.15f
            val fold = w * 0.17f
            val docPath = Path().apply {
                moveTo(left + 10f, top)
                lineTo(left + dw - fold, top)
                lineTo(left + dw, top + fold)
                lineTo(left + dw, top + dh - 10f)
                quadraticBezierTo(left + dw, top + dh, left + dw - 10f, top + dh)
                lineTo(left + 10f, top + dh)
                quadraticBezierTo(left, top + dh, left, top + dh - 10f)
                lineTo(left, top + 10f)
                quadraticBezierTo(left, top, left + 10f, top)
                close()
            }
            drawPath(
                path = docPath,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF38BDF8), Color(0xFF0878F9), Color(0xFF063A9E))
                )
            )
            drawPath(
                path = docPath,
                color = Color.White.copy(alpha = 0.82f),
                style = Stroke(width = 1.8f)
            )
            // Folded corner
            val foldPath = Path().apply {
                moveTo(left + dw - fold, top)
                lineTo(left + dw - fold, top + fold)
                lineTo(left + dw, top + fold)
                close()
            }
            drawPath(foldPath, color = Color.White.copy(alpha = 0.78f))

            // Play icon inside document
            val tri = Path().apply {
                moveTo(w * 0.42f, top + dh * 0.25f)
                lineTo(w * 0.42f, top + dh * 0.56f)
                lineTo(w * 0.63f, top + dh * 0.405f)
                close()
            }
            drawPath(tri, color = Color.White)
        }
        Text(
            text = "M3U",
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.sp,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 22.dp)
        )
    }
}

@Composable
private fun Ps1ThumbArt() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1D4ED8), Color(0xFF0F172A), Color(0xFF030712)),
                    center = Offset(0.5f, 0.45f),
                    radius = 230f
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Soft cyan floor halo
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF38BDF8).copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.78f),
                    radius = w * 0.48f
                ),
                topLeft = Offset(w * 0.06f, h * 0.62f),
                size = Size(w * 0.88f, h * 0.28f)
            )

            // Stylized classic PS1 controller silhouette
            val bodyW = w * 0.68f
            val bodyH = h * 0.28f
            val bx = (w - bodyW) / 2f
            val by = h * 0.30f

            // Left & right angled grips
            drawCircle(
                brush = Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFF64748B))),
                radius = w * 0.145f,
                center = Offset(bx + bodyW * 0.17f, by + bodyH * 0.92f)
            )
            drawCircle(
                brush = Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFF64748B))),
                radius = w * 0.145f,
                center = Offset(bx + bodyW * 0.83f, by + bodyH * 0.92f)
            )

            // Main controller plate
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFF1F5F9), Color(0xFFCBD5E1), Color(0xFF94A3B8)),
                    start = Offset(bx, by),
                    end = Offset(bx, by + bodyH)
                ),
                topLeft = Offset(bx, by),
                size = Size(bodyW, bodyH),
                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx())
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.85f),
                topLeft = Offset(bx, by),
                size = Size(bodyW, bodyH),
                cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                style = Stroke(width = 1.4f)
            )

            // Left D-pad
            val dcx = bx + bodyW * 0.24f
            val dcy = by + bodyH * 0.50f
            drawRect(Color(0xFF334155), Offset(dcx - 8f, dcy - 3f), Size(16f, 6f))
            drawRect(Color(0xFF334155), Offset(dcx - 3f, dcy - 8f), Size(6f, 16f))

            // Right classic 4 action buttons
            val bcx = bx + bodyW * 0.76f
            val bcy = by + bodyH * 0.50f
            drawCircle(Color(0xFF22C55E), radius = 3.6f, center = Offset(bcx, bcy - 7f)) // Triangle
            drawCircle(Color(0xFFEF4444), radius = 3.6f, center = Offset(bcx + 7f, bcy)) // Circle
            drawCircle(Color(0xFF3B82F6), radius = 3.6f, center = Offset(bcx, bcy + 7f)) // Cross
            drawCircle(Color(0xFFEC4899), radius = 3.6f, center = Offset(bcx - 7f, bcy)) // Square

            // Center analog sticks
            drawCircle(Color(0xFF1E293B), radius = 6.2f, center = Offset(w * 0.42f, by + bodyH * 0.86f))
            drawCircle(Color(0xFF1E293B), radius = 6.2f, center = Offset(w * 0.58f, by + bodyH * 0.86f))
            drawCircle(Color(0xFF475569), radius = 3.4f, center = Offset(w * 0.42f, by + bodyH * 0.86f))
            drawCircle(Color(0xFF475569), radius = 3.4f, center = Offset(w * 0.58f, by + bodyH * 0.86f))
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0284C7),
            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.65f)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
        ) {
            Text(
                text = "PS1",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Miniature live visual theme preview swatch rendered inside Settings.
 */
@Composable
fun ThemePreviewSwatch(
    themeKey: String,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 38.dp)
            .clip(shape)
            .border(
                width = 1.dp,
                color = if (themeKey == "blue_glass") Color(0xFF55B7FF) else Color(0xFFCBD5E1),
                shape = shape
            )
    ) {
        when (themeKey) {
            "blue_glass" -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF2889FF), Color(0xFFBFE0FF), Color(0xFFF4F8FF))
                        )
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.88f),
                        topLeft = Offset(w * 0.12f, h * 0.36f),
                        size = Size(w * 0.76f, h * 0.44f),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    drawCircle(
                        color = Color(0xFF0878F9),
                        radius = h * 0.14f,
                        center = Offset(w * 0.28f, h * 0.58f)
                    )
                    drawRoundRect(
                        color = Color(0xFF55B7FF).copy(alpha = 0.75f),
                        topLeft = Offset(w * 0.46f, h * 0.50f),
                        size = Size(w * 0.34f, h * 0.08f),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                    drawRoundRect(
                        color = Color(0xFF9AC5FC),
                        topLeft = Offset(w * 0.46f, h * 0.63f),
                        size = Size(w * 0.24f, h * 0.06f),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                }
            }
            "dark" -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRect(color = DarkBg)
                    drawRoundRect(
                        color = DarkSurface,
                        topLeft = Offset(w * 0.12f, h * 0.28f),
                        size = Size(w * 0.76f, h * 0.48f),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    drawCircle(color = DarkPrimaryBlue, radius = h * 0.13f, center = Offset(w * 0.28f, h * 0.52f))
                }
            }
            else -> {
                val bg = when (themeKey) {
                    "stories" -> StoriesBg
                    "login" -> LoginBg
                    "slate_light" -> Color(0xFFEBF3FE)
                    else -> PureWhiteBg
                }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRect(color = bg)
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.12f, h * 0.28f),
                        size = Size(w * 0.76f, h * 0.48f),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    drawRoundRect(
                        color = Color(0xFFE2E8F0),
                        topLeft = Offset(w * 0.12f, h * 0.28f),
                        size = Size(w * 0.76f, h * 0.48f),
                        cornerRadius = CornerRadius(6f, 6f),
                        style = Stroke(width = 1f)
                    )
                    drawCircle(color = PrimaryBlue, radius = h * 0.12f, center = Offset(w * 0.28f, h * 0.52f))
                }
            }
        }
    }
}

/**
 * Glossy Blue Glass primary pill button used across room-creation flows, lobbies, and dialogs.
 */
@Composable
fun BlueGlassPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    height: Dp = 46.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.5.sp,
    cornerRadius: Dp = 16.dp
) {
    val tokens = appTokens()
    val shape = RoundedCornerShape(cornerRadius)
    val canInteract = enabled && !loading
    Box(
        modifier = modifier
            .height(height)
            .shadow(
                elevation = if (canInteract && tokens.isBlueGlass) 8.dp else 2.dp,
                shape = shape,
                ambientColor = tokens.primary.copy(alpha = 0.35f),
                spotColor = tokens.primary.copy(alpha = 0.40f)
            )
            .clip(shape)
            .background(
                if (canInteract) {
                    Brush.horizontalGradient(
                        colors = listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark)
                    )
                } else {
                    Brush.horizontalGradient(
                        colors = listOf(tokens.primary.copy(alpha = 0.48f), tokens.primaryDark.copy(alpha = 0.48f))
                    )
                }
            )
            .border(1.dp, Color.White.copy(alpha = if (canInteract) 0.55f else 0.25f), shape)
            .clickable(enabled = canInteract, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = Color.White,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Translucent Blue Glass secondary pill button paired with BlueGlassPrimaryButton.
 */
@Composable
fun BlueGlassSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    cornerRadius: Dp = 16.dp,
    contentColor: Color? = null
) {
    val tokens = appTokens()
    val shape = RoundedCornerShape(cornerRadius)
    val fg = contentColor ?: tokens.primary
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(if (tokens.isBlueGlass) tokens.pillBg else tokens.primarySoft)
            .border(
                width = 1.dp,
                color = if (tokens.isBlueGlass) tokens.borderStrong.copy(alpha = 0.72f) else tokens.primary.copy(alpha = 0.35f),
                shape = shape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) fg else fg.copy(alpha = 0.5f),
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = if (enabled) fg else fg.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Thin soft-blue circular story ring around user avatars whenever the user has an active status.
 * Supports WhatsApp-style segmented arcs when a user has multiple statuses.
 * Unviewed segments show a soft glowing sky-blue arc; viewed segments show a muted blue-slate arc.
 */
@Composable
fun StoryAvatarRing(
    hasStory: Boolean,
    hasUnviewed: Boolean = true,
    ringWidth: Dp = 2.4.dp,
    innerPadding: Dp = 2.2.dp,
    segmentCount: Int = 1,
    segmentViewedFlags: List<Boolean> = emptyList(),
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val unviewedColor = Color(0xFF1E8BFF)
    val unviewedHighlight = Color(0xFF66C2FF)
    val viewedColor = Color(0xFFACC2D9)

    val ringModifier = if (hasStory) {
        val count = segmentCount.coerceAtLeast(1)
        if (count <= 1) {
            val ringBrush = if (hasUnviewed) {
                Brush.sweepGradient(
                    colors = listOf(
                        Color(0xFF7EC8FF),
                        Color(0xFF38A3FF),
                        Color(0xFF60B6FF),
                        Color(0xFF0878F9),
                        Color(0xFF7EC8FF)
                    )
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFB5CCE3),
                        Color(0xFF94B4D4)
                    )
                )
            }
            modifier
                .border(width = ringWidth, brush = ringBrush, shape = CircleShape)
                .padding(ringWidth + innerPadding)
        } else {
            modifier
                .drawBehind {
                    val strokePx = ringWidth.toPx()
                    val inset = strokePx / 2f
                    val diameter = (size.minDimension - strokePx).coerceAtLeast(0f)
                    val topLeft = Offset(
                        x = (size.width - diameter) / 2f,
                        y = (size.height - diameter) / 2f
                    )
                    val arcSize = Size(diameter, diameter)
                    val gapDegrees = if (count <= 4) 10f else if (count <= 10) 7f else 4.5f
                    val totalGap = gapDegrees * count
                    val sweep = ((360f - totalGap) / count).coerceAtLeast(4f)
                    val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                    var startAngle = -90f + gapDegrees / 2f
                    for (idx in 0 until count) {
                        val isViewed = if (idx < segmentViewedFlags.size) {
                            segmentViewedFlags[idx]
                        } else {
                            !hasUnviewed
                        }
                        val brush = if (!isViewed) {
                            Brush.linearGradient(
                                colors = listOf(unviewedHighlight, unviewedColor)
                            )
                        } else {
                            Brush.linearGradient(
                                colors = listOf(viewedColor, Color(0xFF96B0CB))
                            )
                        }
                        drawArc(
                            brush = brush,
                            startAngle = startAngle,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = stroke
                        )
                        startAngle += sweep + gapDegrees
                    }
                }
                .padding(ringWidth + innerPadding)
        }
    } else {
        modifier
    }
    Box(
        modifier = ringModifier,
        contentAlignment = Alignment.Center,
        content = content
    )
}


