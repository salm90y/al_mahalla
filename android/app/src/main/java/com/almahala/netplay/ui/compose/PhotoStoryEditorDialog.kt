package com.almahala.netplay.ui.compose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.media.MediaPlayer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Image
import com.almahala.netplay.model.FriendItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

data class StoryDrawPoint(val nx: Float, val ny: Float)

data class StoryDrawStroke(
    val points: List<StoryDrawPoint>,
    val colorArgb: Long,
    val widthRatio: Float
)

data class StoryTextOverlay(
    val id: Long,
    val text: String,
    val colorArgb: Long,
    val hasBgPill: Boolean,
    val nx: Float = 0.5f,
    val ny: Float = 0.45f,
    val fontSizeSp: Float = 24f
)

data class StoryEmojiOverlay(
    val id: Long,
    val emoji: String,
    val nx: Float = 0.5f,
    val ny: Float = 0.5f,
    val scale: Float = 1f
)

data class StoryAudienceSelection(
    val mode: StoryPrivacyMode,
    val excludedIds: Set<String> = emptySet(),
    val onlyIds: Set<String> = emptySet()
)

fun formatAudienceChipLabel(selection: StoryAudienceSelection): String {
    return when (selection.mode) {
        StoryPrivacyMode.ALL -> "جهات اتصالي"
        StoryPrivacyMode.EXCEPT -> {
            if (selection.excludedIds.isEmpty()) "باستثناء..."
            else "باستثناء ${selection.excludedIds.size}"
        }
        StoryPrivacyMode.ONLY -> {
            if (selection.onlyIds.isEmpty()) "فقط مع..."
            else "فقط مع ${selection.onlyIds.size}"
        }
    }
}

private val editorPaletteColors = listOf(
    Color.White,
    Color(0xFF0A6BFF),
    Color(0xFF38BDF8),
    Color(0xFFFF3B30),
    Color(0xFFFFD60A),
    Color(0xFF34C759),
    Color(0xFFBF5AF2),
    Color(0xFF111827)
)

private val editorEmojiList = listOf(
    "😂", "😍", "🔥", "❤️", "😘", "😊", "🙏", "👍",
    "👏", "🥰", "😎", "🤩", "😢", "😭", "😮", "🤯",
    "✨", "🎉", "🎊", "💯", "🌹", "💐", "🫶", "🤝",
    "🇮🇶", "🌙", "⭐", "☀️", "🎵", "🎶", "☕", "🍵",
    "🤍", "💙", "🖤", "💔", "👑", "🦋", "🕊️", "🧿"
)

fun decodeOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 1440): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        if (rotation == 0f) {
            decoded
        } else {
            val matrix = Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated != decoded) decoded.recycle()
            rotated
        }
    }.getOrNull()
}

fun renderEditedPhotoToFile(
    context: Context,
    sourceUri: Uri,
    strokes: List<StoryDrawStroke>,
    texts: List<StoryTextOverlay>,
    emojis: List<StoryEmojiOverlay>
): File? {
    val base = decodeOrientedBitmap(context, sourceUri, 1440) ?: return null
    val mutable = if (base.isMutable && base.config == Bitmap.Config.ARGB_8888) {
        base
    } else {
        val copy = base.copy(Bitmap.Config.ARGB_8888, true)
        if (copy != base) base.recycle()
        copy
    }
    val canvas = AndroidCanvas(mutable)
    val w = mutable.width.toFloat()
    val h = mutable.height.toFloat()
    val minDim = min(w, h)

    // 1. Freehand strokes
    strokes.forEach { stroke ->
        if (stroke.points.size < 2) return@forEach
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.colorArgb.toInt()
            style = Paint.Style.STROKE
            strokeWidth = (stroke.widthRatio * minDim).coerceAtLeast(3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = AndroidPath()
        val first = stroke.points.first()
        path.moveTo(first.nx * w, first.ny * h)
        for (i in 1 until stroke.points.size) {
            val prev = stroke.points[i - 1]
            val curr = stroke.points[i]
            val midX = (prev.nx + curr.nx) * 0.5f * w
            val midY = (prev.ny + curr.ny) * 0.5f * h
            path.quadTo(prev.nx * w, prev.ny * h, midX, midY)
        }
        val last = stroke.points.last()
        path.lineTo(last.nx * w, last.ny * h)
        canvas.drawPath(path, paint)
    }

    // 2. Text overlays
    texts.forEach { overlay ->
        if (overlay.text.isBlank()) return@forEach
        val textSizePx = (overlay.fontSizeSp / 360f) * minDim * 1.15f
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = overlay.colorArgb.toInt()
            textSize = textSizePx.coerceAtLeast(22f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(if (overlay.hasBgPill) 0f else 6f, 0f, 2f, android.graphics.Color.argb(170, 0, 0, 0))
        }
        val maxWidth = (w * 0.82f).roundToInt().coerceAtLeast(100)
        @Suppress("DEPRECATION")
        val layout = StaticLayout(
            overlay.text,
            textPaint,
            maxWidth,
            Layout.Alignment.ALIGN_CENTER,
            1.15f,
            0f,
            false
        )
        var actualTextWidth = 0f
        for (line in 0 until layout.lineCount) {
            actualTextWidth = maxOf(actualTextWidth, layout.getLineWidth(line))
        }
        val boxW = actualTextWidth.coerceAtMost(maxWidth.toFloat())
        val boxH = layout.height.toFloat()
        val cx = overlay.nx * w
        val cy = overlay.ny * h

        if (overlay.hasBgPill) {
            val padX = textSizePx * 0.55f
            val padY = textSizePx * 0.30f
            val pillRect = RectF(
                cx - boxW / 2f - padX,
                cy - boxH / 2f - padY,
                cx + boxW / 2f + padX,
                cy + boxH / 2f + padY
            )
            val isLightText = androidx.core.graphics.ColorUtils.calculateLuminance(overlay.colorArgb.toInt()) > 0.5
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isLightText) android.graphics.Color.argb(165, 8, 22, 42) else android.graphics.Color.argb(230, 255, 255, 255)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(pillRect, textSizePx * 0.45f, textSizePx * 0.45f, bgPaint)
        }
        canvas.save()
        canvas.translate(cx - layout.width / 2f, cy - boxH / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    // 3. Emoji overlays
    emojis.forEach { emojiItem ->
        val emojiSizePx = (minDim * 0.145f * emojiItem.scale).coerceAtLeast(36f)
        val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = emojiSizePx
            textAlign = Paint.Align.CENTER
        }
        val fm = emojiPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        canvas.drawText(
            emojiItem.emoji,
            emojiItem.nx * w,
            emojiItem.ny * h + baselineOffset,
            emojiPaint
        )
    }

    return runCatching {
        val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
        val outFile = File(dir, "story_edited_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { fos ->
            mutable.compress(Bitmap.CompressFormat.JPEG, 88, fos)
        }
        mutable.recycle()
        outFile
    }.getOrNull()
}

@Composable
fun PhotoStoryEditorDialog(
    photoUri: Uri,
    friends: List<FriendItem>,
    initialAudience: StoryAudienceSelection,
    isUploading: Boolean,
    onDismiss: () -> Unit,
    onResolveFileName: (Context, Uri) -> String,
    onPublish: (
        caption: String,
        strokes: List<StoryDrawStroke>,
        texts: List<StoryTextOverlay>,
        emojis: List<StoryEmojiOverlay>,
        musicUri: Uri?,
        musicTitle: String,
        audience: StoryAudienceSelection
    ) -> Unit
) {
    val context = LocalContext.current
    val tokens = appTokens()

    var previewBitmap by remember(photoUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(photoUri) {
        val bmp = withContext(Dispatchers.IO) {
            decodeOrientedBitmap(context, photoUri, 1280)
        }
        previewBitmap = bmp
    }

    var caption by remember { mutableStateOf("") }
    var strokes by remember { mutableStateOf<List<StoryDrawStroke>>(emptyList()) }
    var activeStrokePoints by remember { mutableStateOf<List<StoryDrawPoint>>(emptyList()) }
    var isDrawMode by remember { mutableStateOf(false) }
    var drawColor by remember { mutableStateOf(Color.White) }
    var drawWidthRatio by remember { mutableFloatStateOf(0.014f) }

    var textOverlays by remember { mutableStateOf<List<StoryTextOverlay>>(emptyList()) }
    var editingTextOverlay by remember { mutableStateOf<StoryTextOverlay?>(null) }
    var showTextOverlayInput by remember { mutableStateOf(false) }

    var emojiOverlays by remember { mutableStateOf<List<StoryEmojiOverlay>>(emptyList()) }
    var selectedEmojiId by remember { mutableStateOf<Long?>(null) }
    var showEmojiPicker by remember { mutableStateOf(false) }

    var attachedMusicUri by remember { mutableStateOf<Uri?>(null) }
    var attachedMusicTitle by remember { mutableStateOf("") }
    var isMusicPlaying by remember { mutableStateOf(false) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    var audience by remember { mutableStateOf(initialAudience) }
    var showPrivacyPicker by remember { mutableStateOf(false) }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            attachedMusicUri = uri
            attachedMusicTitle = onResolveFileName(context, uri).ifBlank { "مقطع موسيقي" }
        }
    }

    DisposableEffect(attachedMusicUri) {
        var mp: MediaPlayer? = null
        val uri = attachedMusicUri
        if (uri != null) {
            runCatching {
                mp = MediaPlayer().apply {
                    setDataSource(context, uri)
                    isLooping = true
                    setOnPreparedListener { p ->
                        previewPlayer = p
                    }
                    prepareAsync()
                }
            }
        }
        onDispose {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            previewPlayer = null
            isMusicPlaying = false
        }
    }

    val imageAspect = remember(previewBitmap) {
        val b = previewBitmap
        if (b != null && b.height > 0) (b.width.toFloat() / b.height.toFloat()).coerceIn(0.45f, 2.2f)
        else 9f / 16f
    }

    Dialog(
        onDismissRequest = { if (!isUploading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF050C18))
            ) {
                // Centered Aspect-Locked Image + Drawing + Text + Emoji Canvas (LTR for 1:1 Bitmap baking coordinates)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 64.dp, bottom = 112.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .aspectRatio(imageAspect)
                                .fillMaxSize()
                                .onSizeChanged { canvasSize = it }
                                .clip(RoundedCornerShape(6.dp))
                        ) {
                        val bmp = previewBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = Color(0xFF38BDF8))
                            }
                        }

                        // Freehand Drawing Canvas
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (isDrawMode) {
                                        Modifier.pointerInput(drawColor, drawWidthRatio, canvasSize) {
                                            detectDragGestures(
                                                onDragStart = { start ->
                                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                                        activeStrokePoints = listOf(
                                                            StoryDrawPoint(
                                                                (start.x / canvasSize.width).coerceIn(0f, 1f),
                                                                (start.y / canvasSize.height).coerceIn(0f, 1f)
                                                            )
                                                        )
                                                    }
                                                },
                                                onDrag = { change, _ ->
                                                    change.consume()
                                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                                        val p = change.position
                                                        activeStrokePoints = activeStrokePoints + StoryDrawPoint(
                                                            (p.x / canvasSize.width).coerceIn(0f, 1f),
                                                            (p.y / canvasSize.height).coerceIn(0f, 1f)
                                                        )
                                                    }
                                                },
                                                onDragEnd = {
                                                    if (activeStrokePoints.size >= 2) {
                                                        strokes = strokes + StoryDrawStroke(
                                                            points = activeStrokePoints,
                                                            colorArgb = drawColor.toArgb().toLong(),
                                                            widthRatio = drawWidthRatio
                                                        )
                                                    }
                                                    activeStrokePoints = emptyList()
                                                },
                                                onDragCancel = {
                                                    activeStrokePoints = emptyList()
                                                }
                                            )
                                        }
                                    } else Modifier
                                )
                        ) {
                            val w = size.width
                            val h = size.height
                            val minDim = min(w, h)
                            fun drawOneStroke(points: List<StoryDrawPoint>, color: Color, widthRatio: Float) {
                                if (points.size < 2) return
                                val path = Path()
                                path.moveTo(points.first().nx * w, points.first().ny * h)
                                for (i in 1 until points.size) {
                                    val prev = points[i - 1]
                                    val curr = points[i]
                                    path.quadraticBezierTo(
                                        prev.nx * w,
                                        prev.ny * h,
                                        (prev.nx + curr.nx) * 0.5f * w,
                                        (prev.ny + curr.ny) * 0.5f * h
                                    )
                                }
                                path.lineTo(points.last().nx * w, points.last().ny * h)
                                drawPath(
                                    path = path,
                                    color = color,
                                    style = Stroke(
                                        width = (widthRatio * minDim).coerceAtLeast(3f),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                            strokes.forEach { s ->
                                drawOneStroke(s.points, Color(s.colorArgb.toInt()), s.widthRatio)
                            }
                            if (activeStrokePoints.size >= 2) {
                                drawOneStroke(activeStrokePoints, drawColor, drawWidthRatio)
                            }
                        }

                        // Draggable Text Overlays
                        textOverlays.forEach { item ->
                            var localNx by remember(item.id, item.nx) { mutableFloatStateOf(item.nx) }
                            var localNy by remember(item.id, item.ny) { mutableFloatStateOf(item.ny) }
                            val textColor = Color(item.colorArgb.toInt())
                            val isLight = (textColor.red * 0.299f + textColor.green * 0.587f + textColor.blue * 0.114f) > 0.5f
                            Box(
                                modifier = Modifier
                                    .offset {
                                        IntOffset(
                                            x = ((localNx - 0.5f) * canvasSize.width).roundToInt(),
                                            y = ((localNy - 0.5f) * canvasSize.height).roundToInt()
                                        )
                                    }
                                    .align(Alignment.Center)
                                    .then(
                                        if (!isDrawMode) {
                                            Modifier
                                                .pointerInput(item.id, canvasSize) {
                                                    detectDragGestures(
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
                                                            if (canvasSize.width > 0 && canvasSize.height > 0) {
                                                                localNx = (localNx + dragAmount.x / canvasSize.width).coerceIn(0.08f, 0.92f)
                                                                localNy = (localNy + dragAmount.y / canvasSize.height).coerceIn(0.08f, 0.92f)
                                                            }
                                                        },
                                                        onDragEnd = {
                                                            textOverlays = textOverlays.map {
                                                                if (it.id == item.id) it.copy(nx = localNx, ny = localNy) else it
                                                            }
                                                        }
                                                    )
                                                }
                                                .clickable {
                                                    editingTextOverlay = item
                                                    showTextOverlayInput = true
                                                }
                                        } else Modifier
                                    )
                                    .then(
                                        if (item.hasBgPill) {
                                            Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    if (isLight) Color(0xAA08162A) else Color(0xE6FFFFFF)
                                                )
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        } else Modifier.padding(4.dp)
                                    )
                            ) {
                                Text(
                                    text = item.text,
                                    color = textColor,
                                    fontSize = item.fontSizeSp.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        // Draggable Emoji / Sticker Overlays
                        emojiOverlays.forEach { item ->
                            var localNx by remember(item.id, item.nx) { mutableFloatStateOf(item.nx) }
                            var localNy by remember(item.id, item.ny) { mutableFloatStateOf(item.ny) }
                            val isSelected = selectedEmojiId == item.id
                            Box(
                                modifier = Modifier
                                    .offset {
                                        IntOffset(
                                            x = ((localNx - 0.5f) * canvasSize.width).roundToInt(),
                                            y = ((localNy - 0.5f) * canvasSize.height).roundToInt()
                                        )
                                    }
                                    .align(Alignment.Center)
                                    .then(
                                        if (!isDrawMode) {
                                            Modifier
                                                .pointerInput(item.id, canvasSize) {
                                                    detectDragGestures(
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
                                                            if (canvasSize.width > 0 && canvasSize.height > 0) {
                                                                localNx = (localNx + dragAmount.x / canvasSize.width).coerceIn(0.08f, 0.92f)
                                                                localNy = (localNy + dragAmount.y / canvasSize.height).coerceIn(0.08f, 0.92f)
                                                            }
                                                        },
                                                        onDragEnd = {
                                                            emojiOverlays = emojiOverlays.map {
                                                                if (it.id == item.id) it.copy(nx = localNx, ny = localNy) else it
                                                            }
                                                        }
                                                    )
                                                }
                                                .clickable {
                                                    selectedEmojiId = if (isSelected) null else item.id
                                                }
                                        } else Modifier
                                    )
                            ) {
                                Text(
                                    text = item.emoji,
                                    fontSize = (42f * item.scale).sp
                                )
                                if (isSelected && !isDrawMode) {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .offset(y = (-28).dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.Black.copy(alpha = 0.72f))
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Remove,
                                            contentDescription = "تصغير",
                                            tint = Color.White,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable {
                                                    emojiOverlays = emojiOverlays.map {
                                                        if (it.id == item.id) it.copy(scale = (it.scale - 0.2f).coerceAtLeast(0.6f)) else it
                                                    }
                                                }
                                        )
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "تكبير",
                                            tint = Color.White,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable {
                                                    emojiOverlays = emojiOverlays.map {
                                                        if (it.id == item.id) it.copy(scale = (it.scale + 0.2f).coerceAtMost(2.2f)) else it
                                                    }
                                                }
                                        )
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "حذف",
                                            tint = Color(0xFFFF6B6B),
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable {
                                                    emojiOverlays = emojiOverlays.filterNot { it.id == item.id }
                                                    selectedEmojiId = null
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }

                // Top Toolbar (Close, Undo, Music, Emoji, Text, Draw)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (!isUploading) onDismiss() },
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (strokes.isNotEmpty()) {
                                IconButton(
                                    onClick = { strokes = strokes.dropLast(1) },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                ) {
                                    Icon(Icons.Default.Undo, contentDescription = "تراجع", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                            }
                            IconButton(
                                onClick = { musicPicker.launch("audio/*") },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(
                                        if (attachedMusicUri != null) tokens.primary else Color.Black.copy(alpha = 0.45f),
                                        CircleShape
                                    )
                            ) {
                                Icon(Icons.Default.MusicNote, contentDescription = "إضافة موسيقى", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    isDrawMode = false
                                    showEmojiPicker = !showEmojiPicker
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(
                                        if (showEmojiPicker) tokens.primary else Color.Black.copy(alpha = 0.45f),
                                        CircleShape
                                    )
                            ) {
                                Icon(Icons.Default.EmojiEmotions, contentDescription = "ابتسامات وملصقات", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    isDrawMode = false
                                    showEmojiPicker = false
                                    editingTextOverlay = null
                                    showTextOverlayInput = true
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                            ) {
                                Icon(Icons.Default.Title, contentDescription = "إضافة نص", tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                            IconButton(
                                onClick = {
                                    showEmojiPicker = false
                                    selectedEmojiId = null
                                    isDrawMode = !isDrawMode
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(
                                        if (isDrawMode) tokens.primary else Color.Black.copy(alpha = 0.45f),
                                        CircleShape
                                    )
                            ) {
                                Icon(Icons.Default.Brush, contentDescription = "رسم وتأشير", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    // Attached Music Preview Pill
                    if (attachedMusicUri != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color(0xCC0D2345),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isMusicPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "معاينة",
                                        tint = Color(0xFF7EC8FF),
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable {
                                                previewPlayer?.let { mp ->
                                                    runCatching {
                                                        if (mp.isPlaying) {
                                                            mp.pause()
                                                            isMusicPlaying = false
                                                        } else {
                                                            mp.start()
                                                            isMusicPlaying = true
                                                        }
                                                    }
                                                }
                                            }
                                    )
                                    Text(
                                        text = attachedMusicTitle.ifBlank { "موسيقى مرفقة" },
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 180.dp)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "إزالة الموسيقى",
                                        tint = Color.White.copy(alpha = 0.78f),
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable {
                                                attachedMusicUri = null
                                                attachedMusicTitle = ""
                                            }
                                    )
                                }
                            }
                        }
                    }

                    // Draw Tool Color + Brush Width Strip
                    if (isDrawMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            LazyRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(editorPaletteColors) { c ->
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(c)
                                            .border(
                                                width = if (drawColor == c) 2.5.dp else 1.dp,
                                                color = if (drawColor == c) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.5f),
                                                shape = CircleShape
                                            )
                                            .clickable { drawColor = c }
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 8.dp)
                            ) {
                                listOf(0.008f to 10, 0.014f to 15, 0.024f to 20).forEach { (ratio, dpSize) ->
                                    Box(
                                        modifier = Modifier
                                            .size(dpSize.dp)
                                            .clip(CircleShape)
                                            .background(if (drawWidthRatio == ratio) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.7f))
                                            .clickable { drawWidthRatio = ratio }
                                    )
                                }
                                if (strokes.isNotEmpty()) {
                                    Text(
                                        text = "مسح",
                                        color = Color(0xFFFF8080),
                                        fontSize = 11.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        modifier = Modifier
                                            .padding(start = 6.dp)
                                            .clickable { strokes = emptyList() }
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Caption + Privacy Chip + Send Button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showEmojiPicker) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color(0xE80C1B33),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                        ) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(8),
                                contentPadding = PaddingValues(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                gridItems(editorEmojiList) { em ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                val newId = System.currentTimeMillis() + (1..999).random()
                                                emojiOverlays = emojiOverlays + StoryEmojiOverlay(
                                                    id = newId,
                                                    emoji = em,
                                                    nx = 0.5f,
                                                    ny = 0.48f,
                                                    scale = 1f
                                                )
                                                selectedEmojiId = newId
                                                showEmojiPicker = false
                                            }
                                            .padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(text = em, fontSize = 24.sp)
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(26.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(26.dp))
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            BasicTextField(
                                value = caption,
                                onValueChange = { caption = it },
                                textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontFamily = TajawalFontFamily),
                                cursorBrush = SolidColor(Color.White),
                                maxLines = 2,
                                decorationBox = { inner ->
                                    if (caption.isEmpty()) {
                                        Text(
                                            text = "أضف تعليقاً لحالتك...",
                                            color = Color.White.copy(alpha = 0.65f),
                                            fontSize = 14.sp,
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                    inner()
                                }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark)))
                                .clickable(enabled = !isUploading) {
                                    onPublish(
                                        caption,
                                        strokes,
                                        textOverlays,
                                        emojiOverlays,
                                        attachedMusicUri,
                                        attachedMusicTitle,
                                        audience
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isUploading) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Icon(Icons.Default.Send, contentDescription = "نشر", tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }
                    }

                    // Interactive Audience / Privacy Selector Chip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        Surface(
                            onClick = { showPrivacyPicker = true },
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Black.copy(alpha = 0.48f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = Color(0xFF7EC8FF),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = formatAudienceChipLabel(audience),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTextOverlayInput) {
        PhotoOverlayTextInputDialog(
            initial = editingTextOverlay,
            onDismiss = {
                showTextOverlayInput = false
                editingTextOverlay = null
            },
            onDelete = { id ->
                textOverlays = textOverlays.filterNot { it.id == id }
                showTextOverlayInput = false
                editingTextOverlay = null
            },
            onConfirm = { newText, colorArgb, hasPill ->
                val existing = editingTextOverlay
                if (existing != null) {
                    textOverlays = textOverlays.map {
                        if (it.id == existing.id) it.copy(text = newText, colorArgb = colorArgb, hasBgPill = hasPill) else it
                    }
                } else {
                    textOverlays = textOverlays + StoryTextOverlay(
                        id = System.currentTimeMillis() + (1..999).random(),
                        text = newText,
                        colorArgb = colorArgb,
                        hasBgPill = hasPill,
                        nx = 0.5f,
                        ny = 0.45f
                    )
                }
                showTextOverlayInput = false
                editingTextOverlay = null
            }
        )
    }

    if (showPrivacyPicker) {
        StoryPrivacyDialog(
            friends = friends,
            initialAudience = audience,
            onDismiss = { showPrivacyPicker = false },
            onConfirmAudience = { chosen ->
                audience = chosen
                showPrivacyPicker = false
            }
        )
    }
}

@Composable
private fun PhotoOverlayTextInputDialog(
    initial: StoryTextOverlay?,
    onDismiss: () -> Unit,
    onDelete: (Long) -> Unit,
    onConfirm: (text: String, colorArgb: Long, hasPill: Boolean) -> Unit
) {
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var selectedColor by remember { mutableStateOf(initial?.let { Color(it.colorArgb.toInt()) } ?: Color.White) }
    var hasBgPill by remember { mutableStateOf(initial?.hasBgPill ?: true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismiss) {
                            Text("إلغاء", color = Color.White.copy(alpha = 0.8f), fontFamily = TajawalFontFamily)
                        }
                        if (initial != null) {
                            TextButton(onClick = { onDelete(initial.id) }) {
                                Text("حذف", color = Color(0xFFFF6B6B), fontFamily = TajawalFontFamily)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            onClick = { hasBgPill = !hasBgPill },
                            shape = RoundedCornerShape(14.dp),
                            color = if (hasBgPill) Color.White else Color.White.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = "خلفية",
                                color = if (hasBgPill) Color(0xFF0A6BFF) else Color.White,
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Surface(
                            onClick = {
                                if (text.isNotBlank()) {
                                    onConfirm(text.trim(), selectedColor.toArgb().toLong(), hasBgPill)
                                } else {
                                    onDismiss()
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFF0A6BFF)
                        ) {
                            Text(
                                text = "تم",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val isLight = (selectedColor.red * 0.299f + selectedColor.green * 0.587f + selectedColor.blue * 0.114f) > 0.5f
                    Box(
                        modifier = Modifier
                            .then(
                                if (hasBgPill) {
                                    Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isLight) Color(0xAA08162A) else Color(0xE6FFFFFF))
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                } else Modifier
                            )
                    ) {
                        BasicTextField(
                            value = text,
                            onValueChange = { if (it.length <= 160) text = it },
                            textStyle = TextStyle(
                                color = selectedColor,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                textAlign = TextAlign.Center
                            ),
                            cursorBrush = SolidColor(selectedColor),
                            decorationBox = { inner ->
                                if (text.isEmpty()) {
                                    Text(
                                        text = "اكتب نصاً...",
                                        color = selectedColor.copy(alpha = 0.6f),
                                        fontSize = 22.sp,
                                        fontFamily = TajawalFontFamily,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                inner()
                            }
                        )
                    }
                }

                LazyRow(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    items(editorPaletteColors) { c ->
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (selectedColor == c) 2.5.dp else 1.dp,
                                    color = if (selectedColor == c) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.5f),
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = c }
                        )
                    }
                }
            }
        }
    }
}
