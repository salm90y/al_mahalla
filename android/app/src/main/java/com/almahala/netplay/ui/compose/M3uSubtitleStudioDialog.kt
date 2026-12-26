package com.almahala.netplay.ui.compose

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val SUBTITLE_TEXT_COLOR_PRESETS = listOf(
    0xFFFFFFFFL to "أبيض",
    0xFFFDE047L to "أصفر",
    0xFF67E8F9L to "سماوي",
    0xFF86EFACL to "أخضر",
    0xFFFDBA74L to "ذهبي",
    0xFFF9A8D4L to "وردي",
    0xFFCBD5E1L to "فضي",
    0xFF0F172AL to "داكن"
)

private val SUBTITLE_BG_COLOR_PRESETS = listOf(
    0xFF000000L to "أسود",
    0xFF0F172AL to "كحلي",
    0xFF1E3A8AL to "ملكي",
    0xFF1F2937L to "فحمي",
    0xFF422006L to "عنبر",
    0xFF4C0519L to "عنابي"
)

private val SUBTITLE_OUTLINE_COLOR_PRESETS = listOf(
    0xFF000000L to "أسود",
    0xFF0F172AL to "كحلي",
    0xFF1E40AFL to "أزرق",
    0xFF78350FL to "بني",
    0xFFFFFFFFL to "أبيض"
)

private val FPS_PRESETS = listOf(
    1.0f to "1.000× قياسي",
    0.95904f to "25→23.976",
    1.04271f to "23.976→25",
    0.96000f to "25→24",
    1.04167f to "24→25"
)

/**
 * Renders the styled Arabic subtitle line right inside the bottom of the video player box.
 * Uses zero-polling cue-edge scheduling locked to MediaStreamPlaybackHolder's real-time clock,
 * and an isolated GPU graphicsLayer so video frames stay silky smooth with zero stutter.
 */
@Composable
internal fun BoxScope.M3uVideoSubtitleOverlay(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { M3uSubtitleManager.ensurePrefsLoaded(context) }

    val isEnabled = M3uSubtitleManager.isEnabled
    val style = M3uSubtitleManager.style
    val cues = M3uSubtitleManager.immutableCues
    val offsetMs = M3uSubtitleManager.offsetMs
    val timeScale = M3uSubtitleManager.timeScale
    val syncEpoch = M3uSubtitleManager.syncEpoch
    val clockRev = MediaStreamPlaybackHolder.playbackClockRevision
    val isPlaying = MediaStreamPlaybackHolder.isPlaying
    val isResolving = MediaStreamPlaybackHolder.isResolvingStream
    val activeCandId = M3uSubtitleManager.activeCandidate?.id

    var activeCueText by remember { mutableStateOf("") }

    LaunchedEffect(isEnabled, activeCandId, cues, offsetMs, timeScale, syncEpoch, clockRev, isPlaying, isResolving) {
        if (!isEnabled || cues.isEmpty()) {
            if (activeCueText.isNotEmpty()) activeCueText = ""
            return@LaunchedEffect
        }
        while (true) {
            val posMs = MediaStreamPlaybackHolder.getExactPlaybackPositionMs()
            val window = SubtitleSmartEngine.findActiveCueWindow(
                cues = cues,
                videoTimeMs = posMs,
                offsetMs = offsetMs,
                timeScale = timeScale
            )
            if (window.text != activeCueText) {
                activeCueText = window.text
            }
            // Park completely with zero CPU wakeups while paused or buffering
            if (!MediaStreamPlaybackHolder.isActivelyPlaying()) {
                return@LaunchedEffect
            }
            val speed = MediaStreamPlaybackHolder.getPlaybackSpeedSafe()
            val rawWait = (window.nextBoundaryInMs.toDouble() / speed.toDouble()).toLong()
            val sleepMs = if (rawWait <= 180L) (rawWait + 3L).coerceAtLeast(24L) else rawWait.coerceAtMost(1200L)
            delay(sleepMs)
        }
    }

    if (!isEnabled || activeCueText.isBlank()) return

    val hAlign = when (style.alignment) {
        SubtitleAlignOption.RIGHT -> Alignment.BottomEnd
        SubtitleAlignOption.LEFT -> Alignment.BottomStart
        SubtitleAlignOption.CENTER -> Alignment.BottomCenter
    }

    Box(
        modifier = modifier
            .align(hAlign)
            .graphicsLayer { }
            .padding(
                start = 10.dp,
                end = 10.dp,
                bottom = style.bottomOffsetDp.dp
            )
            .fillMaxWidth(style.maxWidthFraction.coerceIn(0.50f, 0.98f)),
        contentAlignment = when (style.alignment) {
            SubtitleAlignOption.RIGHT -> Alignment.CenterEnd
            SubtitleAlignOption.LEFT -> Alignment.CenterStart
            SubtitleAlignOption.CENTER -> Alignment.Center
        }
    ) {
        StyledSubtitleBubble(text = activeCueText, style = style)
    }
}

@Composable
internal fun StyledSubtitleBubble(
    text: String,
    style: SubtitleStyleConfig,
    modifier: Modifier = Modifier
) {
    val fontFamily = remember(style.fontOption) { style.fontOption.toComposeFontFamily() }
    val textShadow = remember(style.outlineDp, style.outlineColorArgb, style.textOpacity) {
        if (style.outlineDp > 0.05f) {
            Shadow(
                color = style.outlineColor(),
                offset = Offset(
                    x = (style.outlineDp * 0.55f).coerceIn(0.4f, 1.8f),
                    y = (style.outlineDp * 0.65f).coerceIn(0.5f, 2.0f)
                ),
                blurRadius = (style.outlineDp * 1.15f).coerceIn(0.5f, 2.2f)
            )
        } else null
    }
    val textColor = remember(style.textColorArgb, style.textOpacity) { style.textColor() }
    val bgColor = remember(style.bgColorArgb, style.bgOpacity) { style.bgColor() }
    val hasBg = style.bgOpacity > 0.01f
    val shape = remember(style.cornerRadiusDp) { RoundedCornerShape(style.cornerRadiusDp.dp) }

    Box(
        modifier = modifier
            .then(if (hasBg) Modifier.background(bgColor, shape) else Modifier)
            .padding(
                horizontal = style.paddingHorizontalDp.dp,
                vertical = style.paddingVerticalDp.dp
            )
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = style.fontSizeSp.sp,
            lineHeight = (style.fontSizeSp * style.lineSpacingMultiplier).sp,
            fontFamily = fontFamily,
            fontWeight = if (style.isBold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.isItalic) FontStyle.Italic else FontStyle.Normal,
            textAlign = style.alignment.toTextAlign(),
            style = TextStyle(shadow = textShadow)
        )
    }
}

/**
 * Compact floating CC pill button anchored inside the top corner of the M3U video player box.
 */
@Composable
internal fun BoxScope.M3uSubtitleOverlayButton(
    onClick: () -> Unit
) {
    val isEnabled = M3uSubtitleManager.isEnabled
    val isLoading = M3uSubtitleManager.isLoading
    val hasCues = M3uSubtitleManager.cues.isNotEmpty()
    val hasMismatch = M3uSubtitleManager.syncAdvice?.isMismatchDetected == true

    val bgColor = when {
        hasMismatch && isEnabled -> Color(0xD9D97706)
        hasCues && isEnabled -> Color(0xD92563EB)
        else -> Color(0x990F172A)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(
            0.8.dp,
            if (hasCues && isEnabled) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.25f)
        ),
        shadowElevation = 2.dp,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = 8.dp, end = 8.dp)
            .height(26.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 1.6.dp,
                    modifier = Modifier.size(11.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Subtitles,
                    contentDescription = "الترجمة العربية",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = when {
                    isLoading -> "..."
                    hasCues && isEnabled -> "عربي"
                    else -> "CC"
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = Color.White
            )
            if (hasMismatch && isEnabled) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(Color(0xFFFDE047), CircleShape)
                )
            }
        }
    }
}

private enum class SubtitleStudioTab(val label: String) {
    AUTO("تلقائي"),
    SYNC("مزامنة"),
    STYLE("التصميم"),
    ROOM("عام")
}

@Composable
internal fun M3uSubtitleStudioDialog(
    roomTitle: String,
    currentStreamUrl: String,
    currentMediaTitle: String,
    videoDurationSec: Float,
    isLiveStream: Boolean,
    hasPlaybackPermission: Boolean,
    isDark: Boolean,
    onBroadcastSubtitleToRoom: (url: String, label: String, lang: String, offsetMs: Long, timeScale: Float, enabled: Boolean, isEmbeddedHls: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { M3uSubtitleManager.ensurePrefsLoaded(context) }

    val tokens = appTokens()
    val coroutineScope = rememberCoroutineScope()
    val dialogBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val borderCol = if (isDark) DarkBorder else Color(0xFFDBEAFE)
    val primaryCol = tokens.primary
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    var selectedTab by remember { mutableStateOf(SubtitleStudioTab.AUTO) }
    val style = M3uSubtitleManager.style
    val identity = M3uSubtitleManager.detectedIdentity
    val candidates = M3uSubtitleManager.candidates
    val searchMatches = M3uSubtitleManager.searchMatches
    val activeCandidate = M3uSubtitleManager.activeCandidate
    val cues = M3uSubtitleManager.cues
    val offsetMs = M3uSubtitleManager.offsetMs
    val timeScale = M3uSubtitleManager.timeScale
    val syncAdvice = M3uSubtitleManager.syncAdvice
    val isLoading = M3uSubtitleManager.isLoading
    val statusMsg = M3uSubtitleManager.statusMessage
    val errorText = M3uSubtitleManager.errorText
    val isEnabled = M3uSubtitleManager.isEnabled

    var searchQuery by remember(identity?.cleanTitle) {
        mutableStateOf(identity?.cleanTitle?.ifBlank { currentMediaTitle } ?: currentMediaTitle)
    }
    var searchYear by remember(identity?.year) { mutableStateOf(identity?.year?.toString().orEmpty()) }
    var searchIsSeries by remember(identity?.isSeries) { mutableStateOf(identity?.isSeries ?: false) }
    var searchSeason by remember(identity?.season) { mutableStateOf(identity?.season?.toString() ?: "1") }
    var searchEpisode by remember(identity?.episode) { mutableStateOf(identity?.episode?.toString() ?: "1") }
    var customSubUrl by remember { mutableStateOf("") }
    var showCustomUrlBox by remember { mutableStateOf(false) }

    var liveVideoPosMs by remember { mutableLongStateOf(MediaStreamPlaybackHolder.getExactPlaybackPositionMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            liveVideoPosMs = MediaStreamPlaybackHolder.getExactPlaybackPositionMs()
            delay(350)
        }
    }

    LaunchedEffect(cues.size, videoDurationSec) {
        if (cues.isNotEmpty() && videoDurationSec > 120f) {
            M3uSubtitleManager.refreshSyncAdvice(videoDurationSec)
        }
    }

    val localSubFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        var name = "ترجمة محلية.srt"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx) ?: name
                }
            }
        }
        M3uSubtitleManager.loadFromLocalUri(context, uri, name, videoDurationSec)
    }

    fun emitSyncIfAllowed() {
        val act = activeCandidate
        if (hasPlaybackPermission && style.syncWithRoom && act != null && act.sourceName != "ملف محلي") {
            onBroadcastSubtitleToRoom(act.url, act.label, act.lang, M3uSubtitleManager.offsetMs, M3uSubtitleManager.timeScale, M3uSubtitleManager.isEnabled, act.isEmbeddedHls)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = dialogBg,
                border = BorderStroke(1.dp, borderCol),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .heightIn(min = 420.dp, max = 670.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(primaryCol.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Subtitles, contentDescription = null, tint = primaryCol, modifier = Modifier.size(19.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "استوديو الترجمة العربية الذكية",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    statusMsg.ifBlank { if (isEnabled && cues.isNotEmpty()) "${cues.size} سطر جاهز" else "تعرّف تلقائي ومزامنة دقيقة" },
                                    fontSize = 10.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = if (cues.isNotEmpty() && isEnabled) Color(0xFF16A34A) else textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Switch(
                                checked = isEnabled,
                                onCheckedChange = { next ->
                                    M3uSubtitleManager.setSubtitleEnabled(context, next)
                                    emitSyncIfAllowed()
                                },
                                modifier = Modifier.height(26.dp),
                                colors = SwitchDefaults.colors(checkedTrackColor = primaryCol)
                            )
                            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Segmented Tab Row
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = subtleBg,
                        border = BorderStroke(1.dp, borderCol),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            SubtitleStudioTab.values().forEach { tab ->
                                val selected = selectedTab == tab
                                Surface(
                                    onClick = { selectedTab = tab },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (selected) primaryCol else Color.Transparent,
                                    modifier = Modifier.weight(1f).height(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            tab.label,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            fontFamily = TajawalFontFamily,
                                            color = if (selected) Color.White else textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (selectedTab) {
                            SubtitleStudioTab.AUTO -> {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Smart Search & Title Detection Card
                                    item {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = subtleBg,
                                            border = BorderStroke(1.dp, borderCol),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        "اسم الفيلم / المسلسل",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = textPrimary
                                                    )
                                                    if (!identity?.imdbId.isNullOrBlank()) {
                                                        Surface(shape = RoundedCornerShape(6.dp), color = primaryCol.copy(alpha = 0.14f)) {
                                                            Text(
                                                                identity?.imdbId.orEmpty(),
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = primaryCol,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                }

                                                OutlinedTextField(
                                                    value = searchQuery,
                                                    onValueChange = { searchQuery = it },
                                                    placeholder = { Text("مثال: Interstellar أو Breaking Bad", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(11.dp),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                    keyboardActions = KeyboardActions(onSearch = {
                                                        M3uSubtitleManager.manualSearch(searchQuery, searchYear, searchSeason, searchEpisode, searchIsSeries)
                                                    }),
                                                    modifier = Modifier.fillMaxWidth(),
                                                    textStyle = TextStyle(fontSize = 12.sp, color = textPrimary, fontFamily = TajawalFontFamily)
                                                )

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    OutlinedTextField(
                                                        value = searchYear,
                                                        onValueChange = { if (it.length <= 4) searchYear = it.filter(Char::isDigit) },
                                                        label = { Text("السنة", fontSize = 9.5.sp, fontFamily = TajawalFontFamily) },
                                                        singleLine = true,
                                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                        shape = RoundedCornerShape(10.dp),
                                                        modifier = Modifier.weight(0.9f),
                                                        textStyle = TextStyle(fontSize = 11.sp, color = textPrimary)
                                                    )
                                                    FilterChip(
                                                        selected = !searchIsSeries,
                                                        onClick = { searchIsSeries = false },
                                                        label = { Text("فيلم", fontSize = 10.sp, fontFamily = TajawalFontFamily) }
                                                    )
                                                    FilterChip(
                                                        selected = searchIsSeries,
                                                        onClick = { searchIsSeries = true },
                                                        label = { Text("مسلسل", fontSize = 10.sp, fontFamily = TajawalFontFamily) }
                                                    )
                                                }

                                                if (searchIsSeries) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                                        OutlinedTextField(
                                                            value = searchSeason,
                                                            onValueChange = { searchSeason = it.filter(Char::isDigit).take(2) },
                                                            label = { Text("الموسم", fontSize = 9.5.sp, fontFamily = TajawalFontFamily) },
                                                            singleLine = true,
                                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                            shape = RoundedCornerShape(10.dp),
                                                            modifier = Modifier.weight(1f),
                                                            textStyle = TextStyle(fontSize = 11.sp, color = textPrimary)
                                                        )
                                                        OutlinedTextField(
                                                            value = searchEpisode,
                                                            onValueChange = { searchEpisode = it.filter(Char::isDigit).take(3) },
                                                            label = { Text("الحلقة", fontSize = 9.5.sp, fontFamily = TajawalFontFamily) },
                                                            singleLine = true,
                                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                            shape = RoundedCornerShape(10.dp),
                                                            modifier = Modifier.weight(1f),
                                                            textStyle = TextStyle(fontSize = 11.sp, color = textPrimary)
                                                        )
                                                    }
                                                }

                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Button(
                                                        onClick = {
                                                            M3uSubtitleManager.manualSearch(searchQuery, searchYear, searchSeason, searchEpisode, searchIsSeries)
                                                        },
                                                        shape = RoundedCornerShape(10.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = primaryCol),
                                                        modifier = Modifier.weight(1.2f).height(38.dp),
                                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                                    ) {
                                                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("بحث وجلب ترجمة", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            M3uSubtitleManager.autoResolveForStream(
                                                                context = context,
                                                                streamUrl = currentStreamUrl,
                                                                rawTitle = currentMediaTitle,
                                                                videoDurationSec = videoDurationSec,
                                                                isLive = isLiveStream,
                                                                forceReload = true
                                                            ) { picked ->
                                                                if (hasPlaybackPermission && style.syncWithRoom) {
                                                                    onBroadcastSubtitleToRoom(picked.url, picked.label, picked.lang, 0L, 1.0f, true, picked.isEmbeddedHls)
                                                                }
                                                            }
                                                        },
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, borderCol),
                                                        modifier = Modifier.weight(0.8f).height(38.dp),
                                                        contentPadding = PaddingValues(horizontal = 6.dp)
                                                    ) {
                                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = primaryCol, modifier = Modifier.size(15.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("تلقائي", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryCol)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Quick Import Buttons (Local SRT/VTT & Direct URL)
                                    item {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    localSubFileLauncher.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream", "*/*"))
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, borderCol),
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp)
                                            ) {
                                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = primaryCol, modifier = Modifier.size(15.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("ملف SRT / VTT", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textPrimary)
                                            }
                                            OutlinedButton(
                                                onClick = { showCustomUrlBox = !showCustomUrlBox },
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, borderCol),
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp)
                                            ) {
                                                Icon(Icons.Default.Link, contentDescription = null, tint = primaryCol, modifier = Modifier.size(15.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("رابط ترجمة", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textPrimary)
                                            }
                                        }
                                    }

                                    if (showCustomUrlBox) {
                                        item {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = customSubUrl,
                                                    onValueChange = { customSubUrl = it },
                                                    placeholder = { Text("https://.../arabic.srt", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.weight(1f),
                                                    textStyle = TextStyle(fontSize = 11.sp, color = textPrimary)
                                                )
                                                Button(
                                                    onClick = {
                                                        M3uSubtitleManager.loadFromCustomUrl(customSubUrl, videoDurationSec) { picked ->
                                                            if (hasPlaybackPermission && style.syncWithRoom) {
                                                                onBroadcastSubtitleToRoom(picked.url, picked.label, picked.lang, 0L, 1.0f, true, picked.isEmbeddedHls)
                                                            }
                                                        }
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = primaryCol),
                                                    modifier = Modifier.height(48.dp)
                                                ) {
                                                    Text("تشغيل", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = Color.White)
                                                }
                                            }
                                        }
                                    }

                                    if (isLoading) {
                                        item {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                CircularProgressIndicator(color = primaryCol, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(statusMsg, fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textSecondary)
                                            }
                                        }
                                    }

                                    if (!errorText.isNullOrBlank()) {
                                        item {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = Color(0xFFFEF2F2),
                                                border = BorderStroke(1.dp, Color(0xFFFECACA)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    errorText,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFFB91C1C),
                                                    modifier = Modifier.padding(9.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Matched Titles Chips (pick alternative movie/year if auto picked the wrong one)
                                    if (searchMatches.size > 1) {
                                        item {
                                            Text("نتائج مطابقة للفيلم:", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                items(searchMatches, key = { it.imdbId }) { match ->
                                                    val isChosen = identity?.imdbId == match.imdbId
                                                    Surface(
                                                        onClick = {
                                                            M3uSubtitleManager.selectMediaMatch(
                                                                match,
                                                                searchSeason.toIntOrNull(),
                                                                searchEpisode.toIntOrNull()
                                                            )
                                                        },
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (isChosen) primaryCol else subtleBg,
                                                        border = BorderStroke(1.dp, if (isChosen) primaryCol else borderCol)
                                                    ) {
                                                        Text(
                                                            "${match.title}${match.year?.let { " ($it)" }.orEmpty()}",
                                                            fontSize = 10.5.sp,
                                                            fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Normal,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isChosen) Color.White else textPrimary,
                                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Subtitle Candidates List (Arabic prioritized at top)
                                    if (candidates.isNotEmpty()) {
                                        item {
                                            Text(
                                                "ملفات الترجمة المتاحة (${candidates.size}):",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary
                                            )
                                        }
                                        items(candidates, key = { it.id }) { cand ->
                                            val isSelected = activeCandidate?.url == cand.url
                                            Surface(
                                                onClick = {
                                                    M3uSubtitleManager.selectCandidate(cand, videoDurationSec) { loaded ->
                                                        if (hasPlaybackPermission && style.syncWithRoom && loaded.sourceName != "ملف محلي") {
                                                            onBroadcastSubtitleToRoom(loaded.url, loaded.label, loaded.lang, 0L, 1.0f, true, loaded.isEmbeddedHls)
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isSelected) primaryCol.copy(alpha = 0.12f) else subtleBg,
                                                border = BorderStroke(1.dp, if (isSelected) primaryCol else borderCol),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.ClosedCaption,
                                                        contentDescription = null,
                                                        tint = if (isSelected) Color(0xFF16A34A) else if (cand.isArabic) primaryCol else textSecondary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            cand.label,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = textPrimary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            "${cand.sourceName} • ${cand.scoreReason}" + if (cand.releaseName.isNotBlank()) " • ${cand.releaseName}" else "",
                                                            fontSize = 9.5.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = textSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    if (cand.isArabic) {
                                                        Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFFDCFCE7)) {
                                                            Text("عربي", fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF15803D), modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SubtitleStudioTab.SYNC -> {
                                val cueListState = rememberLazyListState()
                                val currentSubTimeMs = ((liveVideoPosMs - offsetMs).toDouble() / timeScale.coerceIn(0.8f, 1.25f).toDouble()).toLong()
                                val currentLiveLine = remember(cues.size, liveVideoPosMs, offsetMs, timeScale) {
                                    SubtitleSmartEngine.findActiveCueText(cues, liveVideoPosMs, offsetMs, timeScale)
                                }

                                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    // Smart FPS Drift Advice Banner
                                    if (syncAdvice != null) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (syncAdvice.isMismatchDetected) Color(0xFFFFFBEB) else Color(0xFFF0FDF4),
                                            border = BorderStroke(1.dp, if (syncAdvice.isMismatchDetected) Color(0xFFFCD34D) else Color(0xFFBBF7D0)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    if (syncAdvice.isMismatchDetected) Icons.Default.SyncProblem else Icons.Default.Verified,
                                                    contentDescription = null,
                                                    tint = if (syncAdvice.isMismatchDetected) Color(0xFFD97706) else Color(0xFF16A34A),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    syncAdvice.message,
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (syncAdvice.isMismatchDetected) Color(0xFF92400E) else Color(0xFF166534),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (syncAdvice.isMismatchDetected) {
                                                    Button(
                                                        onClick = {
                                                            M3uSubtitleManager.applyRecommendedScale()
                                                            emitSyncIfAllowed()
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                        modifier = Modifier.height(28.dp)
                                                    ) {
                                                        Text("مزامنة", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Current offset & video time card
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = subtleBg,
                                        border = BorderStroke(1.dp, borderCol),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "إزاحة الوقت: ${String.format(Locale.US, "%+.2f", offsetMs / 1000f)} ثانية",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = primaryCol
                                                )
                                                Text(
                                                    "وقت الفيلم: ${formatStreamTime(liveVideoPosMs / 1000f)}",
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary
                                                )
                                            }

                                            Slider(
                                                value = (offsetMs / 1000f).coerceIn(-60f, 60f),
                                                onValueChange = { M3uSubtitleManager.setExactOffset((it * 1000f).toLong()) },
                                                onValueChangeFinished = { emitSyncIfAllowed() },
                                                valueRange = -60f..60f,
                                                colors = SliderDefaults.colors(thumbColor = primaryCol, activeTrackColor = primaryCol)
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                listOf(-5000L to "-5ث", -1000L to "-1ث", -500L to "-0.5", -100L to "-0.1", 0L to "تصفير", 100L to "+0.1", 500L to "+0.5", 1000L to "+1ث", 5000L to "+5ث")
                                                    .forEach { (delta, label) ->
                                                        Surface(
                                                            onClick = {
                                                                if (delta == 0L) M3uSubtitleManager.setExactOffset(0L)
                                                                else M3uSubtitleManager.adjustOffset(delta)
                                                                emitSyncIfAllowed()
                                                            },
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = if (delta == 0L) primaryCol.copy(alpha = 0.14f) else dialogBg,
                                                            border = BorderStroke(1.dp, borderCol)
                                                        ) {
                                                            Text(
                                                                label,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = if (delta == 0L) primaryCol else textPrimary,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                                            )
                                                        }
                                                    }
                                            }

                                            // FPS / Time-stretch selector
                                            Text("ضبط سرعة / إطارات الترجمة (FPS):", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = TajawalFontFamily, color = textSecondary)
                                            Row(
                                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                FPS_PRESETS.forEach { (scaleVal, lbl) ->
                                                    val active = kotlin.math.abs(timeScale - scaleVal) < 0.002f
                                                    Surface(
                                                        onClick = {
                                                            M3uSubtitleManager.setExactTimeScale(scaleVal)
                                                            emitSyncIfAllowed()
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = if (active) primaryCol else dialogBg,
                                                        border = BorderStroke(1.dp, if (active) primaryCol else borderCol)
                                                    ) {
                                                        Text(
                                                            lbl,
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (active) Color.White else textPrimary,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            if (currentLiveLine.isNotBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = Color(0xFF0F172A),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        currentLiveLine,
                                                        fontSize = 11.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color.White,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Tap-to-Sync Cue List (Magic Feature!)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "اضغط على الجملة المنطوقة الآن للمزامنة الفورية:",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                        if (cues.isNotEmpty()) {
                                            TextButton(
                                                onClick = {
                                                    val idx = cues.indexOfFirst { it.startMs >= currentSubTimeMs }.coerceAtLeast(0)
                                                    coroutineScope.launch {
                                                        try { cueListState.animateScrollToItem(idx) } catch (_: Throwable) {}
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(24.dp)
                                            ) {
                                                Text("انتقال للحالي", fontSize = 9.5.sp, fontFamily = TajawalFontFamily, color = primaryCol)
                                            }
                                        }
                                    }

                                    if (cues.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                            Text("اختر ملف ترجمة أولاً من تبويب \"تلقائي\"", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = textSecondary)
                                        }
                                    } else {
                                        LazyColumn(
                                            state = cueListState,
                                            modifier = Modifier.fillMaxWidth().weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            items(cues, key = { it.index }) { cue ->
                                                val isNow = currentSubTimeMs in cue.startMs..cue.endMs
                                                Surface(
                                                    onClick = {
                                                        val posNow = MediaStreamPlaybackHolder.getExactPlaybackPositionMs()
                                                        M3uSubtitleManager.tapToSyncCue(cue, posNow)
                                                        emitSyncIfAllowed()
                                                        Toast.makeText(context, "تم قفل المزامنة عند ${formatStreamTime(posNow / 1000f)} ✓", Toast.LENGTH_SHORT).show()
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isNow) primaryCol.copy(alpha = 0.14f) else subtleBg,
                                                    border = BorderStroke(1.dp, if (isNow) primaryCol else borderCol),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Text(
                                                            formatStreamTime(cue.startMs / 1000f),
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = primaryCol
                                                        )
                                                        Text(
                                                            cue.text.replace("\n", " "),
                                                            fontSize = 11.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = textPrimary,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Icon(Icons.Default.MyLocation, contentDescription = "مزامنة هنا", tint = primaryCol, modifier = Modifier.size(15.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SubtitleStudioTab.STYLE -> {
                                Column(
                                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    // Live Video Preview Box
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(126.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(Color(0xFF0F172A), Color(0xFF1E293B), Color(0xFF020617))
                                                )
                                            )
                                            .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                                    ) {
                                        Text(
                                            "معاينة مباشرة داخل إطار الفيديو",
                                            fontSize = 9.5.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = Color.White.copy(alpha = 0.55f),
                                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                                        )
                                        val alignPreview = when (style.alignment) {
                                            SubtitleAlignOption.RIGHT -> Alignment.BottomEnd
                                            SubtitleAlignOption.LEFT -> Alignment.BottomStart
                                            SubtitleAlignOption.CENTER -> Alignment.BottomCenter
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(alignPreview)
                                                .padding(start = 8.dp, end = 8.dp, bottom = style.bottomOffsetDp.coerceAtMost(68f).dp)
                                                .fillMaxWidth(style.maxWidthFraction.coerceIn(0.50f, 0.98f)),
                                            contentAlignment = when (style.alignment) {
                                                SubtitleAlignOption.RIGHT -> Alignment.CenterEnd
                                                SubtitleAlignOption.LEFT -> Alignment.CenterStart
                                                SubtitleAlignOption.CENTER -> Alignment.Center
                                            }
                                        ) {
                                            StyledSubtitleBubble(
                                                text = "\u200Fمرحباً بك، هذه معاينة للترجمة العربية\nبتنسيقك ومكانك المخصص!",
                                                style = style
                                            )
                                        }
                                    }

                                    // 1. Font Family
                                    StyleSectionTitle("نوع الخط", textPrimary)
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(SubtitleFontOption.values()) { fontOpt ->
                                            val sel = style.fontOption == fontOpt
                                            Surface(
                                                onClick = { M3uSubtitleManager.updateStyle(context, style.copy(fontOption = fontOpt)) },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (sel) primaryCol else subtleBg,
                                                border = BorderStroke(1.dp, if (sel) primaryCol else borderCol)
                                            ) {
                                                Text(
                                                    fontOpt.label,
                                                    fontSize = 11.sp,
                                                    fontFamily = fontOpt.toComposeFontFamily(),
                                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (sel) Color.White else textPrimary,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }

                                    // 2. Text Color
                                    StyleSectionTitle("لون الخط", textPrimary)
                                    ColorPresetRow(
                                        presets = SUBTITLE_TEXT_COLOR_PRESETS,
                                        selectedArgb = style.textColorArgb,
                                        borderCol = borderCol,
                                        onPick = { M3uSubtitleManager.updateStyle(context, style.copy(textColorArgb = it)) }
                                    )

                                    // 3. Size & Bold/Italic
                                    StyleSliderRow(
                                        label = "حجم الخط",
                                        valueLabel = "${style.fontSizeSp.toInt()} sp",
                                        value = style.fontSizeSp,
                                        range = 10f..30f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(fontSizeSp = it)) }
                                    )

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = style.isBold,
                                            onClick = { M3uSubtitleManager.updateStyle(context, style.copy(isBold = !style.isBold)) },
                                            label = { Text("عريض (Bold)", fontSize = 10.5.sp, fontFamily = TajawalFontFamily) }
                                        )
                                        FilterChip(
                                            selected = style.isItalic,
                                            onClick = { M3uSubtitleManager.updateStyle(context, style.copy(isItalic = !style.isItalic)) },
                                            label = { Text("مائل (Italic)", fontSize = 10.5.sp, fontFamily = TajawalFontFamily) }
                                        )
                                    }

                                    // 4. Text Opacity & Shadow/Outline
                                    StyleSliderRow(
                                        label = "نسبة وضوح / شفافية النص",
                                        valueLabel = "${(style.textOpacity * 100).toInt()}%",
                                        value = style.textOpacity,
                                        range = 0.25f..1.0f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(textOpacity = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "سُمك ظل / حد الحروف",
                                        valueLabel = String.format(Locale.US, "%.1f dp", style.outlineDp),
                                        value = style.outlineDp,
                                        range = 0f..4f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(outlineDp = it)) }
                                    )
                                    StyleSectionTitle("لون ظل / حد النص", textPrimary)
                                    ColorPresetRow(
                                        presets = SUBTITLE_OUTLINE_COLOR_PRESETS,
                                        selectedArgb = style.outlineColorArgb,
                                        borderCol = borderCol,
                                        onPick = { M3uSubtitleManager.updateStyle(context, style.copy(outlineColorArgb = it)) }
                                    )

                                    // 5. Background Color & Opacity & Corner Radius
                                    StyleSectionTitle("لون خلفية الترجمة", textPrimary)
                                    ColorPresetRow(
                                        presets = SUBTITLE_BG_COLOR_PRESETS,
                                        selectedArgb = style.bgColorArgb,
                                        borderCol = borderCol,
                                        onPick = { M3uSubtitleManager.updateStyle(context, style.copy(bgColorArgb = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "شفافية الخلفية (0% بدون خلفية)",
                                        valueLabel = "${(style.bgOpacity * 100).toInt()}%",
                                        value = style.bgOpacity,
                                        range = 0f..1f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(bgOpacity = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "استدارة زوايا الخلفية",
                                        valueLabel = "${style.cornerRadiusDp.toInt()} dp",
                                        value = style.cornerRadiusDp,
                                        range = 0f..22f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(cornerRadiusDp = it)) }
                                    )

                                    // 6. Position, Alignment & Dimensions
                                    StyleSectionTitle("المحاذاة والأبعاد والمكان", textPrimary)
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SubtitleAlignOption.values().forEach { al ->
                                            val sel = style.alignment == al
                                            Surface(
                                                onClick = { M3uSubtitleManager.updateStyle(context, style.copy(alignment = al)) },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (sel) primaryCol else subtleBg,
                                                border = BorderStroke(1.dp, if (sel) primaryCol else borderCol),
                                                modifier = Modifier.weight(1f).height(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(al.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (sel) Color.White else textPrimary)
                                                }
                                            }
                                        }
                                    }

                                    StyleSliderRow(
                                        label = "المسافة من أسفل الفيديو (الارتفاع)",
                                        valueLabel = "${style.bottomOffsetDp.toInt()} dp",
                                        value = style.bottomOffsetDp,
                                        range = 0f..110f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(bottomOffsetDp = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "أقصى عرض لمربع الترجمة",
                                        valueLabel = "${(style.maxWidthFraction * 100).toInt()}%",
                                        value = style.maxWidthFraction,
                                        range = 0.50f..0.98f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(maxWidthFraction = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "الهامش الأفقي الداخلي",
                                        valueLabel = "${style.paddingHorizontalDp.toInt()} dp",
                                        value = style.paddingHorizontalDp,
                                        range = 2f..24f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(paddingHorizontalDp = it)) }
                                    )
                                    StyleSliderRow(
                                        label = "الهامش العمودي الداخلي",
                                        valueLabel = "${style.paddingVerticalDp.toInt()} dp",
                                        value = style.paddingVerticalDp,
                                        range = 1f..16f,
                                        primaryCol = primaryCol,
                                        textPrimary = textPrimary,
                                        onChange = { M3uSubtitleManager.updateStyle(context, style.copy(paddingVerticalDp = it)) }
                                    )

                                    OutlinedButton(
                                        onClick = { M3uSubtitleManager.resetStyle(context) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, borderCol),
                                        modifier = Modifier.fillMaxWidth().height(38.dp)
                                    ) {
                                        Icon(Icons.Default.RestartAlt, contentDescription = null, tint = primaryCol, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("استعادة التنسيق الافتراضي", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryCol)
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                            }

                            SubtitleStudioTab.ROOM -> {
                                Column(
                                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = subtleBg,
                                        border = BorderStroke(1.dp, borderCol),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SettingsSwitchRow(
                                                "جلب الترجمة العربية تلقائياً",
                                                "يتعرّف على اسم الفيلم بمجرد سحبه من المتصفح أو اختياره",
                                                style.autoFetchEnabled,
                                                isDark
                                            ) { M3uSubtitleManager.updateStyle(context, style.copy(autoFetchEnabled = it)) }

                                            HorizontalDivider(color = borderCol.copy(alpha = 0.6f))

                                            SettingsSwitchRow(
                                                "مزامنة الترجمة مع أعضاء الغرفة",
                                                "مشاركة ملف الترجمة وضبط الوقت تلقائياً للجميع (للمضيف والمصرح لهم)",
                                                style.syncWithRoom,
                                                isDark
                                            ) { M3uSubtitleManager.updateStyle(context, style.copy(syncWithRoom = it)) }
                                        }
                                    }

                                    if (activeCandidate != null && hasPlaybackPermission && activeCandidate.sourceName != "ملف محلي") {
                                        Button(
                                            onClick = {
                                                onBroadcastSubtitleToRoom(activeCandidate.url, activeCandidate.label, activeCandidate.lang, offsetMs, timeScale, isEnabled, activeCandidate.isEmbeddedHls)
                                                Toast.makeText(context, "تمت مشاركة الترجمة ومزامنتها مع الغرفة ✓", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = primaryCol),
                                            modifier = Modifier.fillMaxWidth().height(42.dp)
                                        ) {
                                            Icon(Icons.Default.Sync, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("دفع ومزامنة الترجمة للجميع الآن", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            M3uSubtitleManager.disableCurrentSubtitle()
                                            if (hasPlaybackPermission && style.syncWithRoom) {
                                                onBroadcastSubtitleToRoom("", "", "", 0L, 1.0f, false, false)
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                                        modifier = Modifier.fillMaxWidth().height(40.dp)
                                    ) {
                                        Icon(Icons.Default.SubtitlesOff, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("إيقاف وإزالة الترجمة الحالية", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFFDC2626))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleSectionTitle(title: String, textColor: Color) {
    Text(
        text = title,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = TajawalFontFamily,
        color = textColor
    )
}

@Composable
private fun StyleSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    primaryCol: Color,
    textPrimary: Color,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textPrimary)
            Text(valueLabel, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = primaryCol)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = primaryCol, activeTrackColor = primaryCol)
        )
    }
}

@Composable
private fun ColorPresetRow(
    presets: List<Pair<Long, String>>,
    selectedArgb: Long,
    borderCol: Color,
    onPick: (Long) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(presets) { (argb, label) ->
            val selected = argb == selectedArgb
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onPick(argb) }
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (selected) 2.5.dp else 1.dp, if (selected) Color(0xFF2563EB) else borderCol, CircleShape)
                )
                Text(label, fontSize = 8.5.sp, fontFamily = TajawalFontFamily, color = if (selected) Color(0xFF2563EB) else Color(0xFF64748B))
            }
        }
    }
}
