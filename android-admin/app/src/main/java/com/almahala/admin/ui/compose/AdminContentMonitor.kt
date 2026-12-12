package com.almahala.admin.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.almahala.admin.model.AdminCallRecordItem
import com.almahala.admin.model.AdminCategorizedContent
import com.almahala.admin.model.AdminMediaContentItem
import com.almahala.admin.model.AdminMessageItem
import com.almahala.admin.model.AdminStats
import com.almahala.admin.model.AdminUser
import com.almahala.admin.model.LiveRoomItem
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatDurationSeconds
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.model.normalizeArabicCallStatus
import com.almahala.admin.network.AdminApiClient
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream

private enum class ContentCategory(val title: String, val icon: ImageVector, val accent: Color) {
    IMAGES("الصور", Icons.Default.Image, CommandCyan),
    VIDEOS("الفيديوهات", Icons.Default.OndemandVideo, CommandViolet),
    VOICES("البصمات", Icons.Default.Mic, CommandEmerald),
    MESSAGES("الرسائل", Icons.Default.Message, CommandGold),
    FILES("الملفات", Icons.Default.InsertDriveFile, Color(0xFF38BDF8)),
    VOICE_CALLS("الاتصال الصوتي", Icons.Default.Call, Color(0xFF34D399)),
    VIDEO_CALLS("مكالمات الكاميرا", Icons.Default.Videocam, Color(0xFFF472B6)),
    ROOMS("الغرف", Icons.Default.LiveTv, CommandGold)
}

@Composable
fun CategorizedMonitorTab(
    stats: AdminStats?,
    content: AdminCategorizedContent,
    mediaTotalBytes: Long,
    liveRooms: List<LiveRoomItem>,
    filteredUser: AdminUser?,
    isLoadingContent: Boolean,
    isDark: Boolean,
    onClearUserFilter: () -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    var activeCategory by remember { mutableStateOf(ContentCategory.IMAGES) }
    var searchQuery by remember { mutableStateOf("") }

    var adminM3uPlaylists by remember { mutableStateOf<List<AdminApiClient.AdminM3uPlaylist>>(emptyList()) }
    var m3uCategory by remember { mutableStateOf("tv") }
    var m3uName by remember { mutableStateOf("") }
    var m3uUrl by remember { mutableStateOf("") }
    var m3uContent by remember { mutableStateOf("") }
    var isSavingM3u by remember { mutableStateOf(false) }
    var showClearAllM3uConfirm by remember { mutableStateOf(false) }
    var isClearingAllM3u by remember { mutableStateOf(false) }
    val m3uFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("تعذر قراءة الملف")
                if (raw.length > 2_000_000) throw IllegalArgumentException("ملف M3U أكبر من 2MB")
                if (!raw.contains("#EXTM3U", true) && !raw.contains("#EXTINF", true)) {
                    throw IllegalArgumentException("الملف المحدد ليس قائمة M3U صالحة")
                }
                m3uContent = raw
                if (m3uName.isBlank()) m3uName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "قائمة M3U"
                Toast.makeText(context, "تم تحميل ملف M3U", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, it.message ?: "تعذر قراءة ملف M3U", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        AdminApiClient.fetchAdminM3uPlaylists(context) { ok, list, _ ->
            if (ok) adminM3uPlaylists = list
        }
    }

    var previewImageItem by remember { mutableStateOf<AdminMediaContentItem?>(null) }
    var playVideoItem by remember { mutableStateOf<AdminMediaContentItem?>(null) }
    var playVoiceItem by remember { mutableStateOf<AdminMediaContentItem?>(null) }
    var readMessageItem by remember { mutableStateOf<AdminMessageItem?>(null) }
    var readFileItem by remember { mutableStateOf<AdminMediaContentItem?>(null) }
    var callDetailsItem by remember { mutableStateOf<AdminCallRecordItem?>(null) }

    val q = remember(searchQuery) { searchQuery.trim().lowercase() }

    val images = remember(content.images, q) {
        if (q.isEmpty()) content.images
        else content.images.filter {
            it.senderName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.fileName.lowercase().contains(q) ||
                it.caption.lowercase().contains(q)
        }
    }
    val videos = remember(content.videos, q) {
        if (q.isEmpty()) content.videos
        else content.videos.filter {
            it.senderName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.fileName.lowercase().contains(q)
        }
    }
    val voices = remember(content.voices, q) {
        if (q.isEmpty()) content.voices
        else content.voices.filter {
            it.senderName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.fileName.lowercase().contains(q)
        }
    }
    val messages = remember(content.messages, q) {
        if (q.isEmpty()) content.messages
        else content.messages.filter {
            it.senderName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.content.lowercase().contains(q)
        }
    }
    val files = remember(content.files, q) {
        if (q.isEmpty()) content.files
        else content.files.filter {
            it.senderName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.fileName.lowercase().contains(q)
        }
    }
    val voiceCalls = remember(content.voiceCalls, q) {
        if (q.isEmpty()) content.voiceCalls
        else content.voiceCalls.filter {
            it.callerName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.status.lowercase().contains(q)
        }
    }
    val videoCalls = remember(content.videoCalls, q) {
        if (q.isEmpty()) content.videoCalls
        else content.videoCalls.filter {
            it.callerName.lowercase().contains(q) ||
                it.receiverName.lowercase().contains(q) ||
                it.status.lowercase().contains(q)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Active user filter banner (when jumped from Accounts tab)
        if (filteredUser != null) {
            Surface(
                color = primaryAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "عرض محتوى الحساب: ${filteredUser.displayName}",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = primaryAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "@${filteredUser.username} — جميع الأقسام مفلترة لهذا المستخدم",
                            fontFamily = TajawalFontFamily,
                            fontSize = 11.sp,
                            color = textMuted
                        )
                    }
                    TextButton(onClick = onClearUserFilter) {
                        Text("عرض الجميع", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = CommandRose)
                    }
                }
            }
        }

        // Summary & Search Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "بحث داخل ${activeCategory.title} بالاسم، النص أو اسم الملف...",
                        fontFamily = TajawalFontFamily,
                        fontSize = 12.sp
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = primaryAccent) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "مسح")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // 8 Categorized Tabs Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val categoryCounts = mapOf(
                    ContentCategory.IMAGES to content.images.size,
                    ContentCategory.VIDEOS to content.videos.size,
                    ContentCategory.VOICES to content.voices.size,
                    ContentCategory.MESSAGES to content.messages.size,
                    ContentCategory.FILES to content.files.size,
                    ContentCategory.VOICE_CALLS to content.voiceCalls.size,
                    ContentCategory.VIDEO_CALLS to content.videoCalls.size,
                    ContentCategory.ROOMS to liveRooms.size
                )
                ContentCategory.values().forEach { cat ->
                    val active = activeCategory == cat
                    val count = categoryCounts[cat] ?: 0
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = if (active) cat.accent.copy(alpha = 0.18f) else panel,
                        border = BorderStroke(1.dp, if (active) cat.accent else border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { activeCategory = cat }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = cat.icon,
                                contentDescription = cat.title,
                                tint = if (active) cat.accent else textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${cat.title} ($count)",
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                                color = if (active) cat.accent else textPrimary
                            )
                        }
                    }
                }
            }
        }

        if (isLoadingContent && content.images.isEmpty() && content.messages.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = primaryAccent)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (activeCategory) {
                ContentCategory.IMAGES -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم الصور (${images.size})",
                            subtitle = "إجمالي التخزين المستخدم: ${formatByteSize(stats?.r2TotalBytes ?: mediaTotalBytes)}",
                            accent = ContentCategory.IMAGES.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (images.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد صور مسجلة", textMuted) }
                    } else {
                        val rows = images.chunked(2)
                        items(rows) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { img ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = panel,
                                        border = BorderStroke(1.dp, border),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { previewImageItem = img }
                                    ) {
                                        Column {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(140.dp)
                                                    .background(elevated)
                                            ) {
                                                AsyncImage(
                                                    model = ImageRequest.Builder(context)
                                                        .data(img.url)
                                                        .crossfade(true)
                                                        .build(),
                                                    contentDescription = img.fileName,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color.Black.copy(alpha = 0.62f),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(6.dp)
                                                ) {
                                                    Text(
                                                        text = formatByteSize(img.fileSize),
                                                        fontSize = 10.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color.White,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text(
                                                    text = img.senderName,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (img.receiverName.isNotBlank()) "← ${img.receiverName}" else img.fileName,
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textMuted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = formatTimestampArabic(img.createdAt),
                                                    fontSize = 9.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textMuted
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                ContentCategory.VIDEOS -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم الفيديوهات (${videos.size})",
                            subtitle = "اضغط على أي فيديو لتشغيله مباشرة داخل التطبيق",
                            accent = ContentCategory.VIDEOS.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (videos.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد فيديوهات مسجلة", textMuted) }
                    } else {
                        items(videos, key = { "vid_${it.id}_${it.createdAt}" }) { vid ->
                            MediaActionCard(
                                title = vid.fileName.ifBlank { "فيديو مرفوع" },
                                participants = "${vid.senderName} ← ${vid.receiverName.ifBlank { "السيرفر" }}",
                                meta = "${formatByteSize(vid.fileSize)} • ${formatTimestampArabic(vid.createdAt)}",
                                actionLabel = "تشغيل الفيديو",
                                icon = Icons.Default.OndemandVideo,
                                accent = ContentCategory.VIDEOS.accent,
                                panel = panel,
                                border = border,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
                                onOpen = { playVideoItem = vid },
                                onDelete = {
                                    deleteMediaOrMsg(context, vid, onRefresh)
                                }
                            )
                        }
                    }
                }

                ContentCategory.VOICES -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم البصمات الصوتية (${voices.size})",
                            subtitle = "اضغط على أي بصمة للاستماع إليها مع شريط التحكم",
                            accent = ContentCategory.VOICES.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (voices.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد بصمات صوتية مسجلة", textMuted) }
                    } else {
                        items(voices, key = { "voice_${it.id}_${it.createdAt}" }) { voice ->
                            val durLabel = if (voice.durationSec > 0) "المدة: ${formatDurationSeconds(voice.durationSec)} • " else ""
                            MediaActionCard(
                                title = voice.fileName.ifBlank { "بصمة صوتية" },
                                participants = "${voice.senderName} ← ${voice.receiverName.ifBlank { "السيرفر" }}",
                                meta = "$durLabel${formatByteSize(voice.fileSize)} • ${formatTimestampArabic(voice.createdAt)}",
                                actionLabel = "تشغيل البصمة",
                                icon = Icons.Default.Mic,
                                accent = ContentCategory.VOICES.accent,
                                panel = panel,
                                border = border,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
                                onOpen = { playVoiceItem = voice },
                                onDelete = {
                                    deleteMediaOrMsg(context, voice, onRefresh)
                                }
                            )
                        }
                    }
                }

                ContentCategory.MESSAGES -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم الرسائل (${messages.size})",
                            subtitle = "جميع الرسائل مفكوكة التشفير — اضغط لقراءة المحادثة كاملة",
                            accent = ContentCategory.MESSAGES.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (messages.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد رسائل نصية مسجلة", textMuted) }
                    } else {
                        items(messages, key = { "msg_${it.id}_${it.createdAt}" }) { msg ->
                            val previewText = when {
                                msg.type == "location" -> "موقع جغرافي: ${msg.locationLat}, ${msg.locationLng}"
                                msg.content.isNotBlank() -> msg.content
                                else -> "[${msg.type}]"
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = panel,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { readMessageItem = msg }
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Default.Message, contentDescription = null, tint = CommandGold, modifier = Modifier.size(16.dp))
                                            Text(
                                                text = "${msg.senderName} ← ${msg.receiverName}",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "قراءة وفتح",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = primaryAccent
                                        )
                                    }
                                    Text(
                                        text = previewText,
                                        fontSize = 13.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = formatTimestampArabic(msg.createdAt),
                                            fontSize = 10.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = textMuted
                                        )
                                        IconButton(
                                            onClick = {
                                                AdminApiClient.deleteMessage(context, msg.id) { ok, err ->
                                                    if (ok) {
                                                        Toast.makeText(context, "تم حذف الرسالة", Toast.LENGTH_SHORT).show()
                                                        onRefresh()
                                                    } else {
                                                        Toast.makeText(context, err ?: "تعذر حذف الرسالة", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ContentCategory.FILES -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم الملفات والمستندات (${files.size})",
                            subtitle = "اضغط لقراءة محتوى الملفات النصية أو فتح الملف بتطبيق مناسب",
                            accent = ContentCategory.FILES.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (files.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد ملفات أو مستندات مرفوعة", textMuted) }
                    } else {
                        items(files, key = { "file_${it.id}_${it.createdAt}" }) { file ->
                            val ext = file.fileName.substringAfterLast('.', "FILE").uppercase()
                            MediaActionCard(
                                title = file.fileName.ifBlank { "ملف مرفق" },
                                participants = "${file.senderName} ← ${file.receiverName.ifBlank { "السيرفر" }}",
                                meta = "$ext • ${formatByteSize(file.fileSize)} • ${formatTimestampArabic(file.createdAt)}",
                                actionLabel = "فتح وقراءة",
                                icon = Icons.Default.Description,
                                accent = ContentCategory.FILES.accent,
                                panel = panel,
                                border = border,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
                                onOpen = { readFileItem = file },
                                onDelete = {
                                    deleteMediaOrMsg(context, file, onRefresh)
                                }
                            )
                        }
                    }
                }

                ContentCategory.VOICE_CALLS -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم الاتصال الصوتي (${voiceCalls.size})",
                            subtitle = "سجل المكالمات الصوتية فقط مع الحالة والمدة",
                            accent = ContentCategory.VOICE_CALLS.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (voiceCalls.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد مكالمات صوتية مسجلة", textMuted) }
                    } else {
                        items(voiceCalls, key = { "vcall_${it.roomId}_${it.createdAt}" }) { call ->
                            CallLogCard(
                                call = call,
                                panel = panel,
                                border = border,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
                                onClick = { callDetailsItem = call }
                            )
                        }
                    }
                }

                ContentCategory.VIDEO_CALLS -> {
                    item {
                        CategoryStorageHeader(
                            title = "قسم مكالمات الكاميرا (${videoCalls.size})",
                            subtitle = "سجل مكالمات الفيديو والكاميرا المباشرة",
                            accent = ContentCategory.VIDEO_CALLS.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    if (videoCalls.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد مكالمات كاميرا مسجلة", textMuted) }
                    } else {
                        items(videoCalls, key = { "camcall_${it.roomId}_${it.createdAt}" }) { call ->
                            CallLogCard(
                                call = call,
                                panel = panel,
                                border = border,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
                                onClick = { callDetailsItem = call }
                            )
                        }
                    }
                }

                ContentCategory.ROOMS -> {
                    item {
                        CategoryStorageHeader(
                            title = "الغرف النشطة (${liveRooms.size})",
                            subtitle = "غرف اليوتيوب والأفلام والتلفزيون وقنوات M3U الجارية الآن",
                            accent = ContentCategory.ROOMS.accent,
                            panel = panel,
                            border = border,
                            textPrimary = textPrimary,
                            textMuted = textMuted
                        )
                    }
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(elevated).border(1.dp, border, RoundedCornerShape(14.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Text("مكتبة قوائم المشاهدة للإدارة", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text("أضف أكثر من ملف M3U وصنّفه حسب الغرفة. تظهر القوائم في الغرفة المطابقة فقط.", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
                            OutlinedButton(
                                onClick = { showClearAllM3uConfirm = true },
                                enabled = !isClearingAllM3u && adminM3uPlaylists.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = CommandRose, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isClearingAllM3u) "جارٍ تنظيف القوائم..." else "مسح جميع قوائم M3U (${adminM3uPlaylists.size})", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = CommandRose)
                            }
                            if (showClearAllM3uConfirm) {
                                AlertDialog(
                                    onDismissRequest = { if (!isClearingAllM3u) showClearAllM3uConfirm = false },
                                    title = { Text("مسح مكتبة قوائم M3U", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
                                    text = { Text("سيتم حذف كل قوائم M3U المحفوظة للفئات الثلاث: القنوات، الأفلام، والمشاهدة الخاصة. لن يتم حذف حسابات المستخدمين.", fontFamily = TajawalFontFamily, fontSize = 13.sp) },
                                    confirmButton = {
                                        Button(
                                            enabled = !isClearingAllM3u,
                                            onClick = {
                                                val ids = adminM3uPlaylists.map { it.id }.distinct()
                                                if (ids.isEmpty()) {
                                                    showClearAllM3uConfirm = false
                                                } else {
                                                    isClearingAllM3u = true
                                                    var completed = 0
                                                    var failed = 0
                                                    ids.forEach { id ->
                                                        AdminApiClient.deleteAdminM3uPlaylist(context, id) { ok, _ ->
                                                            if (!ok) failed++
                                                            completed++
                                                            if (completed == ids.size) {
                                                                isClearingAllM3u = false
                                                                showClearAllM3uConfirm = false
                                                                if (failed == 0) {
                                                                    adminM3uPlaylists = emptyList()
                                                                    Toast.makeText(context, "تم مسح جميع قوائم M3U", Toast.LENGTH_SHORT).show()
                                                                } else {
                                                                    AdminApiClient.fetchAdminM3uPlaylists(context) { loaded, list, _ ->
                                                                        if (loaded) adminM3uPlaylists = list
                                                                    }
                                                                    Toast.makeText(context, "تم حذف ${ids.size - failed} من أصل ${ids.size}", Toast.LENGTH_LONG).show()
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = CommandRose)
                                        ) { Text("مسح الكل", fontFamily = TajawalFontFamily, color = Color.White) }
                                    },
                                    dismissButton = {
                                        TextButton(enabled = !isClearingAllM3u, onClick = { showClearAllM3uConfirm = false }) {
                                            Text("إلغاء", fontFamily = TajawalFontFamily)
                                        }
                                    }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf("tv" to "غرفة القنوات", "movies" to "غرفة الأفلام", "private" to "المشاهدة الخاصة").forEach { (key, label) ->
                                    FilterChip(
                                        selected = m3uCategory == key,
                                        onClick = { m3uCategory = key; if (key != "private") m3uUrl = "" },
                                        label = { Text(label, fontSize = 10.sp, fontFamily = TajawalFontFamily) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = m3uName,
                                onValueChange = { m3uName = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("اسم القائمة", fontFamily = TajawalFontFamily) }
                            )
                            if (m3uCategory == "private") {
                                OutlinedTextField(
                                    value = m3uUrl,
                                    onValueChange = { m3uUrl = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    label = { Text("رابط M3U8 أو TS أو MP4 (اختياري)", fontFamily = TajawalFontFamily) }
                                )
                            } else {
                                Text("غرفتا القنوات والأفلام تستقبلان ملفات قوائم M3U فقط.", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textMuted)
                            }
                            OutlinedButton(
                                onClick = { m3uFilePicker.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("اختيار ملف M3U من الجهاز", fontFamily = TajawalFontFamily, fontSize = 11.sp)
                            }
                            OutlinedTextField(
                                value = m3uContent,
                                onValueChange = { m3uContent = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2,
                                maxLines = 4,
                                label = { Text("محتوى القائمة (اختياري)", fontFamily = TajawalFontFamily) }
                            )
                            Button(
                                enabled = !isSavingM3u && (m3uContent.isNotBlank() || (m3uCategory == "private" && m3uUrl.isNotBlank())),
                                onClick = {
                                    isSavingM3u = true
                                    val count = m3uContent.lineSequence().count { it.trimStart().startsWith("#EXTINF", true) }
                                        .coerceAtLeast(if (m3uUrl.isNotBlank()) 1 else 0)
                                    AdminApiClient.saveAdminM3uPlaylist(
                                        context, m3uCategory, m3uName, m3uUrl, m3uContent, count
                                    ) { ok, _, err ->
                                        isSavingM3u = false
                                        if (ok) {
                                            Toast.makeText(context, "تمت إضافة القائمة إلى الغرفة المحددة", Toast.LENGTH_SHORT).show()
                                            m3uName = ""
                                            m3uUrl = ""
                                            m3uContent = ""
                                            AdminApiClient.fetchAdminM3uPlaylists(context) { loaded, list, _ ->
                                                if (loaded) adminM3uPlaylists = list
                                            }
                                        } else Toast.makeText(context, err ?: "تعذر حفظ القائمة", Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isSavingM3u) "جارٍ الحفظ..." else "إضافة القائمة للغرفة المحددة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                            }
                            val visiblePlaylists = adminM3uPlaylists.filter { it.roomCategory == m3uCategory }
                            Text("القوائم المحفوظة (${visiblePlaylists.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            visiblePlaylists.forEach { playlist ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(panel).padding(9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(playlist.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${playlist.channelCount} عنصر", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textMuted)
                                    }
                                    IconButton(onClick = {
                                        AdminApiClient.deleteAdminM3uPlaylist(context, playlist.id) { ok, err ->
                                            if (ok) adminM3uPlaylists = adminM3uPlaylists.filterNot { it.id == playlist.id }
                                            else Toast.makeText(context, err ?: "تعذر حذف القائمة", Toast.LENGTH_SHORT).show()
                                        }
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف القائمة", tint = CommandRose)
                                    }
                                }
                            }
                        }
                    }
                    item {
                            var showCloseAllConfirm by remember { mutableStateOf(false) }
                            var isClosingAll by remember { mutableStateOf(false) }
                            Button(
                                onClick = { showCloseAllConfirm = true },
                                enabled = !isClosingAll,
                                colors = ButtonDefaults.buttonColors(containerColor = CommandRose),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isClosingAll) "جارٍ حذف جميع الغرف..." else "تنظيف جميع الغرف",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                            }
                            if (showCloseAllConfirm) {
                                AlertDialog(
                                    onDismissRequest = { if (!isClosingAll) showCloseAllConfirm = false },
                                    title = {
                                        Text(
                                            text = "حذف جميع الغرف النشطة",
                                            fontFamily = TajawalFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = CommandRose
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = "سيتم إغلاق وحذف سجلات جميع الغرف (يوتيوب، تلفزيون، أفلام، وغرف M3U) من السيرفر، حتى الغرف غير النشطة. لا يؤثر ذلك على حسابات المستخدمين.",
                                            fontFamily = TajawalFontFamily,
                                            fontSize = 13.sp
                                        )
                                    },
                                    confirmButton = {
                                        Button(
                                            enabled = !isClosingAll,
                                            onClick = {
                                                isClosingAll = true
                                                AdminApiClient.closeAllLiveRooms(context, "all") { ok, count, err ->
                                                    isClosingAll = false
                                                    showCloseAllConfirm = false
                                                    if (ok) {
                                                        Toast.makeText(context, "تم حذف وإغلاق جميع الغرف ($count)", Toast.LENGTH_SHORT).show()
                                                        onRefresh()
                                                    } else {
                                                        Toast.makeText(context, err ?: "تعذر حذف الغرف", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = CommandRose)
                                        ) {
                                            Text("حذف الكل", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(enabled = !isClosingAll, onClick = { showCloseAllConfirm = false }) {
                                            Text("إلغاء", fontFamily = TajawalFontFamily)
                                        }
                                    }
                                )
                            }
                    }
                    if (liveRooms.isEmpty()) {
                        item { EmptyCategoryPlaceholder("لا توجد غرف بث نشطة حالياً", textMuted) }
                    } else {
                        items(liveRooms, key = { "${it.type}_${it.id}" }) { room ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = panel,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Default.OndemandVideo, contentDescription = null, tint = CommandGold, modifier = Modifier.size(24.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(room.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${room.typeLabel} • المضيف: ${room.host} • ${room.viewers} مشاهد", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            AdminApiClient.closeLiveRoom(context, room.id, room.type) { ok, err ->
                                                if (ok) {
                                                    Toast.makeText(context, "تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                                                    onRefresh()
                                                } else {
                                                    Toast.makeText(context, err ?: "تعذر الإغلاق", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CommandRose),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("إغلاق", fontSize = 11.sp, fontFamily = TajawalFontFamily)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 1. Zoomable Image Viewer Dialog
    previewImageItem?.let { item ->
        ImageViewerDialog(
            item = item,
            onDismiss = { previewImageItem = null },
            onDelete = {
                previewImageItem = null
                deleteMediaOrMsg(context, item, onRefresh)
            }
        )
    }

    // 2. Real Video Player Dialog
    playVideoItem?.let { item ->
        VideoPlayerDialog(
            item = item,
            onDismiss = { playVideoItem = null },
            onDelete = {
                playVideoItem = null
                deleteMediaOrMsg(context, item, onRefresh)
            }
        )
    }

    // 3. Real Voice Audio Player Dialog
    playVoiceItem?.let { item ->
        VoicePlayerDialog(
            item = item,
            onDismiss = { playVoiceItem = null },
            onDelete = {
                playVoiceItem = null
                deleteMediaOrMsg(context, item, onRefresh)
            }
        )
    }

    // 4. Full Message Reader + Full Conversation Thread Dialog
    readMessageItem?.let { item ->
        MessageReaderDialog(
            message = item,
            onDismiss = { readMessageItem = null },
            onOpenMedia = { url, kind, title ->
                val temp = AdminMediaContentItem(
                    id = item.id,
                    kind = kind,
                    conversationId = item.conversationId,
                    senderId = item.senderId,
                    senderName = item.senderName,
                    receiverId = item.receiverId,
                    receiverName = item.receiverName,
                    url = url,
                    r2Key = "",
                    fileName = title,
                    fileSize = 0L,
                    durationSec = 0,
                    caption = "",
                    createdAt = item.createdAt
                )
                readMessageItem = null
                when (kind) {
                    "image" -> previewImageItem = temp
                    "video" -> playVideoItem = temp
                    "voice" -> playVoiceItem = temp
                    else -> readFileItem = temp
                }
            },
            onDeleted = {
                readMessageItem = null
                onRefresh()
            }
        )
    }

    // 5. File Content Reader & External Viewer Dialog
    readFileItem?.let { item ->
        FileReaderDialog(
            item = item,
            onDismiss = { readFileItem = null },
            onDelete = {
                readFileItem = null
                deleteMediaOrMsg(context, item, onRefresh)
            }
        )
    }

    // 6. Call Details Dialog (Voice / Camera)
    callDetailsItem?.let { call ->
        CallDetailsDialog(
            call = call,
            onDismiss = { callDetailsItem = null }
        )
    }
}

private fun deleteMediaOrMsg(
    context: Context,
    item: AdminMediaContentItem,
    onRefresh: () -> Unit
) {
    val msgId = item.id
    val r2Key = item.r2Key
    if (msgId.isNotBlank() && !msgId.startsWith("r2_")) {
        AdminApiClient.deleteMessage(context, msgId) { ok, err ->
            if (ok) {
                Toast.makeText(context, "تم الحذف بنجاح", Toast.LENGTH_SHORT).show()
                onRefresh()
            } else if (r2Key.isNotBlank()) {
                AdminApiClient.deleteMediaFile(context, r2Key) { mOk, mErr ->
                    Toast.makeText(context, if (mOk) "تم حذف الملف" else (mErr ?: err ?: "تعذر الحذف"), Toast.LENGTH_SHORT).show()
                    if (mOk) onRefresh()
                }
            } else {
                Toast.makeText(context, err ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
            }
        }
    } else if (r2Key.isNotBlank()) {
        AdminApiClient.deleteMediaFile(context, r2Key) { ok, err ->
            Toast.makeText(context, if (ok) "تم حذف الملف" else (err ?: "تعذر حذف الملف"), Toast.LENGTH_SHORT).show()
            if (ok) onRefresh()
        }
    }
}

@Composable
private fun CategoryStorageHeader(
    title: String,
    subtitle: String,
    accent: Color,
    panel: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = panel,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                Text(subtitle, fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
            }
        }
    }
}

@Composable
private fun EmptyCategoryPlaceholder(label: String, textMuted: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 42.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontFamily = TajawalFontFamily, fontSize = 14.sp, color = textMuted)
    }
}

@Composable
private fun MediaActionCard(
    title: String,
    participants: String,
    meta: String,
    actionLabel: String,
    icon: ImageVector,
    accent: Color,
    panel: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = panel,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onOpen() }
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(participants, fontSize = 11.sp, fontFamily = TajawalFontFamily, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta, fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = accent.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpen() }
            ) {
                Text(
                    text = actionLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun CallLogCard(
    call: AdminCallRecordItem,
    panel: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    onClick: () -> Unit
) {
    val accent = if (call.isVideo) Color(0xFFF472B6) else CommandEmerald
    val statusColor = when (call.status.lowercase()) {
        "connected" -> CommandEmerald
        "declined" -> CommandRose
        "ended" -> CommandCyan
        else -> CommandGold
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = panel,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "${call.callerName} ← ${call.receiverName}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (call.duration.isNotBlank()) "المدة: ${call.duration} • " else ""}${formatTimestampArabic(call.createdAt)}",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textMuted
                )
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = statusColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
            ) {
                Text(
                    text = normalizeArabicCallStatus(call.status),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ImageViewerDialog(
    item: AdminMediaContentItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF505080F))
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(item.url).crossfade(true).build(),
                    contentDescription = item.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = nextScale
                                if (nextScale > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        }
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(14.dp)
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(
                            onClick = { openExternalUrl(context, item.url) },
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(Icons.Default.OpenInNew, contentDescription = "فتح", tint = Color.White)
                        }
                        if (item.r2Key.isNotBlank() || !item.id.startsWith("r2_")) {
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier.background(CommandRose.copy(alpha = 0.75f), CircleShape)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color.White)
                            }
                        }
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                        .navigationBarsPadding()
                        .align(Alignment.BottomCenter)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${item.senderName} ← ${item.receiverName.ifBlank { "التخزين" }}",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                        Text(
                            text = "${item.fileName} • ${formatByteSize(item.fileSize)} • ${formatTimestampArabic(item.createdAt)}",
                            fontFamily = TajawalFontFamily,
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoPlayerDialog(
    item: AdminMediaContentItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var isBuffering by remember { mutableStateOf(true) }
    var hasError by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val mc = MediaController(ctx)
                            mc.setAnchorView(this)
                            setMediaController(mc)
                            setVideoURI(Uri.parse(item.url))
                            setOnPreparedListener { mp ->
                                isBuffering = false
                                mp.isLooping = false
                                start()
                            }
                            setOnErrorListener { _, _, _ ->
                                isBuffering = false
                                hasError = true
                                true
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 560.dp)
                        .align(Alignment.Center)
                )

                if (isBuffering) {
                    CircularProgressIndicator(
                        color = CommandCyan,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                if (hasError) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("تعذر تشغيل الفيديو داخلياً", fontFamily = TajawalFontFamily, color = Color.White)
                        Button(onClick = { openExternalUrl(context, item.url) }) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تشغيل بمشغل خارجي", fontFamily = TajawalFontFamily)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(14.dp)
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(
                            onClick = { openExternalUrl(context, item.url) },
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape)
                        ) {
                            Icon(Icons.Default.OpenInNew, contentDescription = "فتح", tint = Color.White)
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.background(CommandRose.copy(alpha = 0.75f), CircleShape)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = Color.White)
                        }
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .align(Alignment.BottomCenter)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${item.senderName} ← ${item.receiverName}", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("${item.fileName} • ${formatByteSize(item.fileSize)} • ${formatTimestampArabic(item.createdAt)}", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                    }
                }
            }
        }
    }
}

@Composable
private fun VoicePlayerDialog(
    item: AdminMediaContentItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var durationMs by remember { mutableStateOf((item.durationSec * 1000).coerceAtLeast(1000)) }
    var positionMs by remember { mutableStateOf(0) }

    val mediaPlayer = remember(item.url) { MediaPlayer() }

    DisposableEffect(item.url) {
        try {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mediaPlayer.setDataSource(item.url)
            mediaPlayer.setOnPreparedListener { mp ->
                isPrepared = true
                durationMs = mp.duration.coerceAtLeast(1000)
                mp.start()
                isPlaying = true
            }
            mediaPlayer.setOnCompletionListener {
                isPlaying = false
                positionMs = 0
            }
            mediaPlayer.setOnErrorListener { _, _, _ ->
                hasError = true
                isPrepared = false
                true
            }
            mediaPlayer.prepareAsync()
        } catch (_: Exception) {
            hasError = true
        }
        onDispose {
            try {
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
                mediaPlayer.release()
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(isPlaying, isPrepared) {
        while (isPlaying && isPrepared) {
            try {
                positionMs = mediaPlayer.currentPosition
            } catch (_: Exception) {}
            delay(250L)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = null, tint = CommandEmerald)
                    Text("تشغيل البصمة الصوتية", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${item.senderName} ← ${item.receiverName}", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("${item.fileName} • ${formatTimestampArabic(item.createdAt)}", fontFamily = TajawalFontFamily, fontSize = 11.sp)

                    if (hasError) {
                        Text("تعذر تحميل الصوت من الخادم", fontFamily = TajawalFontFamily, color = CommandRose, fontSize = 12.sp)
                    } else if (!isPrepared) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("جارٍ تحميل البصمة الصوتية...", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                    } else {
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                            onValueChange = { nextPos ->
                                positionMs = nextPos.toInt()
                                try {
                                    mediaPlayer.seekTo(positionMs)
                                } catch (_: Exception) {}
                            },
                            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(formatDurationSeconds(positionMs / 1000), fontFamily = TajawalFontFamily, fontSize = 12.sp)
                            Button(
                                onClick = {
                                    try {
                                        if (isPlaying) {
                                            mediaPlayer.pause()
                                            isPlaying = false
                                        } else {
                                            mediaPlayer.start()
                                            isPlaying = true
                                        }
                                    } catch (_: Exception) {}
                                }
                            ) {
                                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isPlaying) "إيقاف مؤقت" else "تشغيل", fontFamily = TajawalFontFamily)
                            }
                            Text(formatDurationSeconds(durationMs / 1000), fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text("إغلاق", fontFamily = TajawalFontFamily)
                }
            },
            dismissButton = {
                TextButton(onClick = onDelete) {
                    Text("حذف", fontFamily = TajawalFontFamily, color = CommandRose)
                }
            }
        )
    }
}

@Composable
private fun MessageReaderDialog(
    message: AdminMessageItem,
    onDismiss: () -> Unit,
    onOpenMedia: (url: String, kind: String, title: String) -> Unit,
    onDeleted: () -> Unit
) {
    val context = LocalContext.current
    var thread by remember { mutableStateOf<List<AdminMessageItem>>(emptyList()) }
    var isLoadingThread by remember { mutableStateOf(true) }

    LaunchedEffect(message.conversationId) {
        if (message.conversationId.isNotBlank()) {
            isLoadingThread = true
            AdminApiClient.fetchConversationThread(context, message.conversationId) { ok, list, _ ->
                isLoadingThread = false
                if (ok && list.isNotEmpty()) {
                    thread = list
                }
            }
        } else {
            isLoadingThread = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = ConsolePanelDark,
                border = BorderStroke(1.dp, ConsoleBorderDark),
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.86f)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ConsoleElevatedDark)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "قارئ الرسائل والمحادثة",
                                fontFamily = TajawalFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = Color.White
                            )
                            Text(
                                text = "${message.senderName} ← ${message.receiverName}",
                                fontFamily = TajawalFontFamily,
                                fontSize = 11.sp,
                                color = CommandCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                        }
                    }

                    // Highlighted selected message with copy & delete
                    Surface(
                        color = CommandGold.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, CommandGold.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("نص الرسالة المحددة:", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = CommandGold)
                            SelectionContainer {
                                Text(
                                    text = message.content.ifBlank { "[${message.type}]" },
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 14.sp,
                                    color = Color.White
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        copyToClipboard(context, message.content)
                                        Toast.makeText(context, "تم نسخ النص", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("نسخ النص", fontFamily = TajawalFontFamily, fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        AdminApiClient.deleteMessage(context, message.id) { ok, err ->
                                            if (ok) {
                                                Toast.makeText(context, "تم حذف الرسالة", Toast.LENGTH_SHORT).show()
                                                onDeleted()
                                            } else {
                                                Toast.makeText(context, err ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CommandRose)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("حذف", fontFamily = TajawalFontFamily, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Chat, contentDescription = null, tint = CommandEmerald, modifier = Modifier.size(16.dp))
                        Text("سجل المحادثة الكامل (${thread.size})", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                    }

                    if (isLoadingThread) {
                        Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CommandEmerald)
                        }
                    } else if (thread.isEmpty()) {
                        Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("لا توجد رسائل أخرى في هذه المحادثة", fontFamily = TajawalFontFamily, color = Color(0xFF94A3B8))
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(thread, key = { "th_${it.id}_${it.createdAt}" }) { item ->
                                val isSelected = item.id == message.id
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) CommandEmerald.copy(alpha = 0.16f) else ConsoleElevatedDark,
                                    border = BorderStroke(1.dp, if (isSelected) CommandEmerald else ConsoleBorderDark),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(item.senderName, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = CommandCyan)
                                            Text(formatTimestampArabic(item.createdAt), fontFamily = TajawalFontFamily, fontSize = 10.sp, color = Color(0xFF94A3B8))
                                        }
                                        if (item.content.isNotBlank()) {
                                            SelectionContainer {
                                                Text(item.content, fontFamily = TajawalFontFamily, fontSize = 13.sp, color = Color.White)
                                            }
                                        }
                                        if (item.mediaUrl.isNotBlank()) {
                                            val kind = when (item.type.lowercase()) {
                                                "image" -> "image"
                                                "video" -> "video"
                                                "voice", "audio", "ptt" -> "voice"
                                                else -> "file"
                                            }
                                            OutlinedButton(
                                                onClick = { onOpenMedia(item.mediaUrl, kind, item.fileName.ifBlank { item.type }) }
                                            ) {
                                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("فتح المرفق (${item.type})", fontFamily = TajawalFontFamily, fontSize = 11.sp)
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
    }
}

@Composable
private fun FileReaderDialog(
    item: AdminMediaContentItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var isLoading by remember { mutableStateOf(true) }
    var textPreview by remember { mutableStateOf<String?>(null) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var detectedMime by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(item.url) {
        isLoading = true
        errorMsg = null
        AdminApiClient.downloadMediaBytes(context, item.url) { ok, bytes, mime, err ->
            isLoading = false
            if (!ok || bytes == null) {
                errorMsg = err ?: "تعذر تحميل الملف"
                return@downloadMediaBytes
            }
            detectedMime = mime
            try {
                val cacheFolder = File(context.cacheDir, "admin_downloads").apply { mkdirs() }
                val safeName = item.fileName.ifBlank { "file_${System.currentTimeMillis()}" }
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val outFile = File(cacheFolder, safeName)
                FileOutputStream(outFile).use { it.write(bytes) }
                downloadedFile = outFile
            } catch (_: Exception) {}

            val lowerName = item.fileName.lowercase()
            val isLikelyText = (mime?.contains("text", ignoreCase = true) == true) ||
                (mime?.contains("json", ignoreCase = true) == true) ||
                (mime?.contains("xml", ignoreCase = true) == true) ||
                lowerName.endsWith(".txt") ||
                lowerName.endsWith(".json") ||
                lowerName.endsWith(".csv") ||
                lowerName.endsWith(".log") ||
                lowerName.endsWith(".xml") ||
                lowerName.endsWith(".md") ||
                lowerName.endsWith(".html")
            if (isLikelyText && bytes.size <= 512 * 1024) {
                textPreview = String(bytes, Charsets.UTF_8)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = ConsolePanelDark,
                border = BorderStroke(1.dp, ConsoleBorderDark),
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.82f)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ConsoleElevatedDark)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.fileName.ifBlank { "عارض الملفات" }, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.senderName} • ${formatByteSize(item.fileSize)}", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = CommandCyan)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
                        when {
                            isLoading -> {
                                Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(color = CommandCyan)
                                    Text("جارٍ تحميل وقراءة الملف...", fontFamily = TajawalFontFamily, color = Color.White)
                                }
                            }
                            errorMsg != null -> {
                                Text(errorMsg ?: "خطأ", fontFamily = TajawalFontFamily, color = CommandRose, modifier = Modifier.align(Alignment.Center))
                            }
                            textPreview != null -> {
                                SelectionContainer {
                                    Text(
                                        text = textPreview ?: "",
                                        fontFamily = TajawalFontFamily,
                                        fontSize = 13.sp,
                                        color = Color(0xFFE2E8F0),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    )
                                }
                            }
                            else -> {
                                Column(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = CommandCyan, modifier = Modifier.size(56.dp))
                                    Text("تم تنزيل الملف بنجاح وجاهز للفتح", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color.White)
                                    Text("النوع: ${detectedMime ?: item.fileName.substringAfterLast('.', "ملف")}", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = Color(0xFF94A3B8))
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val f = downloadedFile
                                if (f != null && f.exists()) {
                                    openLocalFileWithProvider(context, f, detectedMime)
                                } else {
                                    openExternalUrl(context, item.url)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("فتح بتطبيق مناسب", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                        }
                        if (textPreview != null) {
                            OutlinedButton(
                                onClick = {
                                    copyToClipboard(context, textPreview ?: "")
                                    Toast.makeText(context, "تم نسخ محتوى الملف", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CommandRose)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallDetailsDialog(
    call: AdminCallRecordItem,
    onDismiss: () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call, contentDescription = null, tint = if (call.isVideo) Color(0xFFF472B6) else CommandEmerald)
                    Text(if (call.isVideo) "تفاصيل مكالمة الكاميرا" else "تفاصيل الاتصال الصوتي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("المتصل: ${call.callerName} (${call.callerId})", fontFamily = TajawalFontFamily, fontSize = 13.sp)
                    Text("المستقبل: ${call.receiverName} (${call.receiverId})", fontFamily = TajawalFontFamily, fontSize = 13.sp)
                    Text("الحالة: ${normalizeArabicCallStatus(call.status)}", fontFamily = TajawalFontFamily, fontSize = 13.sp)
                    Text("المدة: ${call.duration.ifBlank { "غير مسجلة" }}", fontFamily = TajawalFontFamily, fontSize = 13.sp)
                    Text("وقت البدء: ${formatTimestampArabic(call.createdAt)}", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                    Text("آخر تحديث: ${formatTimestampArabic(call.updatedAt)}", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                    Text("معرف الغرفة: ${call.roomId}", fontFamily = TajawalFontFamily, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text("إغلاق", fontFamily = TajawalFontFamily)
                }
            }
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AlMahalaAdmin", text))
    } catch (_: Exception) {}
}

private fun openExternalUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "لا يوجد تطبيق متوافق لفتح الرابط", Toast.LENGTH_SHORT).show()
    }
}

private fun openLocalFileWithProvider(context: Context, file: File, mimeHint: String?) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val ext = file.extension.lowercase()
        val mime = mimeHint?.substringBefore(';')?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "فتح الملف عبر"))
    } catch (_: Exception) {
        Toast.makeText(context, "تعذر العثور على تطبيق لفتح هذا النوع من الملفات", Toast.LENGTH_SHORT).show()
    }
}
