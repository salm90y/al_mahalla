package com.almahala.admin.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.almahala.admin.model.AdminRoomMediaItem
import com.almahala.admin.model.AdminUser
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient

@Composable
fun AdminRoomMediaTab(
    users: List<AdminUser>,
    isDark: Boolean
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    var selectedTarget by remember { mutableStateOf("movies") } // "movies" | "tv" | "m3u_private"
    var mediaItems by remember { mutableStateOf<List<AdminRoomMediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    var titleInput by remember { mutableStateOf("") }
    var streamUrlInput by remember { mutableStateOf("") }
    var m3uContentInput by remember { mutableStateOf("") }
    var privateFileType by remember { mutableStateOf("m3u") } // "m3u" | "ts" | "m3u8" | "mp4"

    var targetAllUsers by remember { mutableStateOf(true) }
    var selectedUserIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var userSearchQuery by remember { mutableStateOf("") }

    var isSavingOrUploading by remember { mutableStateOf(false) }
    var uploadProgressPct by remember { mutableStateOf(0) }
    var uploadBytesText by remember { mutableStateOf("") }
    var deletingItem by remember { mutableStateOf<AdminRoomMediaItem?>(null) }

    fun reloadMedia() {
        isLoading = true
        AdminApiClient.fetchRoomMediaList(context, selectedTarget) { ok, list, err ->
            isLoading = false
            if (ok) {
                mediaItems = list
            } else if (!err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(selectedTarget) {
        reloadMedia()
    }

    val invitedListForSubmit: List<String> = remember(selectedTarget, targetAllUsers, selectedUserIds) {
        if (selectedTarget != "m3u_private" || targetAllUsers || selectedUserIds.isEmpty()) {
            listOf("*")
        } else {
            selectedUserIds.toList()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        isSavingOrUploading = true
        uploadProgressPct = 0
        uploadBytesText = "جاري قراءة الملف ورفعه..."
        AdminApiClient.uploadRoomMediaFromUri(
            context = context,
            fileUri = uri,
            targetRoom = selectedTarget,
            title = titleInput,
            invitedUserIds = invitedListForSubmit,
            onProgress = { pct, sent, total ->
                uploadProgressPct = pct
                uploadBytesText = if (total > 0L) "${formatByteSize(sent)} / ${formatByteSize(total)} ($pct%)" else "$pct%"
            }
        ) { ok, _, err ->
            isSavingOrUploading = false
            uploadProgressPct = 0
            uploadBytesText = ""
            if (ok) {
                titleInput = ""
                streamUrlInput = ""
                m3uContentInput = ""
                Toast.makeText(context, "تم رفع الملف وتحديث الغرفة بنجاح", Toast.LENGTH_SHORT).show()
                reloadMedia()
            } else {
                Toast.makeText(context, err ?: "فشل رفع الملف", Toast.LENGTH_LONG).show()
            }
        }
    }

    val filteredUsers = remember(users, userSearchQuery) {
        val q = userSearchQuery.trim().lowercase()
        if (q.isEmpty()) users.take(40) else users.filter {
            it.username.lowercase().contains(q) ||
                it.displayName.lowercase().contains(q) ||
                it.email.lowercase().contains(q)
        }.take(40)
    }

    val targetHint = when (selectedTarget) {
        "movies" -> "يقبل ملفات M3U أو روابط قوائم M3U — تضاف تلقائياً داخل غرفة الأفلام الرسمية"
        "tv" -> "يقبل ملفات M3U أو روابط قوائم M3U — تضاف وتُزامن تلقائياً في غرفة القنوات"
        else -> "يقبل ملفات وروابط (.m3u / .ts / .m3u8 / .mp4) — تُنشر مباشرة لغرفة المشاهدة الخاصة"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Room Selector Tabs
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.LiveTv, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(22.dp))
                            Column {
                                Text(
                                    text = "إدارة محتوى غرف البث",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = targetHint,
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted
                                )
                            }
                        }
                        IconButton(onClick = { reloadMedia() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = primaryAccent)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val targets = listOf(
                            Triple("movies", "غرفة الأفلام\n(.m3u)", CommandGold),
                            Triple("tv", "غرفة القنوات\n(.m3u)", CommandCyan),
                            Triple("m3u_private", "المشاهدة الخاصة\n(m3u/ts/m3u8/mp4)", primaryAccent)
                        )
                        targets.forEach { (key, label, accent) ->
                            val active = selectedTarget == key
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) accent.copy(alpha = 0.16f) else elevated,
                                border = BorderStroke(1.dp, if (active) accent else border),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        selectedTarget = key
                                        if (key != "m3u_private") privateFileType = "m3u"
                                    }
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                                    fontFamily = TajawalFontFamily,
                                    color = if (active) accent else textMuted,
                                    lineHeight = 14.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Upload File & Save URL Card
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = when (selectedTarget) {
                            "movies" -> "إضافة قائمة / ملف أفلام M3U"
                            "tv" -> "إضافة قائمة / ملف قنوات M3U"
                            else -> "إضافة بث خاص (M3U / TS / M3U8 / MP4)"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = textPrimary
                    )

                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("اسم العرض / القائمة", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (selectedTarget == "m3u_private") {
                        Text(
                            text = "صيغة الرابط / الملف:",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("m3u" to "M3U", "ts" to "TS", "m3u8" to "M3U8", "mp4" to "MP4").forEach { (ft, lbl) ->
                                val active = privateFileType == ft
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) primaryAccent.copy(alpha = 0.18f) else elevated,
                                    border = BorderStroke(1.dp, if (active) primaryAccent else border),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { privateFileType = ft }
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                        Text(
                                            text = lbl,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) primaryAccent else textMuted
                                        )
                                    }
                                }
                            }
                        }

                        // Target Visibility Picker for Private M3U Watch Room
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = elevated,
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (targetAllUsers) "متاح لجميع الحسابات (*)" else "مخصص لحسابات محددة (${selectedUserIds.size})",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                        Text(
                                            text = "تحديد من يمكنه مشاهدة هذه الغرفة الخاصة",
                                            fontSize = 10.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = textMuted
                                        )
                                    }
                                    Switch(
                                        checked = targetAllUsers,
                                        onCheckedChange = { targetAllUsers = it },
                                        colors = SwitchDefaults.colors(checkedTrackColor = primaryAccent)
                                    )
                                }

                                if (!targetAllUsers) {
                                    OutlinedTextField(
                                        value = userSearchQuery,
                                        onValueChange = { userSearchQuery = it },
                                        placeholder = { Text("ابحث عن حساب بالاسم أو البريد...", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 170.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        filteredUsers.take(8).forEach { u ->
                                            val uid = u.id.ifBlank { u.username }
                                            val isSel = selectedUserIds.contains(uid)
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isSel) primaryAccent.copy(alpha = 0.14f) else panel,
                                                border = BorderStroke(1.dp, if (isSel) primaryAccent else border),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        selectedUserIds = if (isSel) selectedUserIds - uid else selectedUserIds + uid
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "${u.displayName} (@${u.username})",
                                                        fontSize = 12.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Checkbox(
                                                        checked = isSel,
                                                        onCheckedChange = { checked ->
                                                            selectedUserIds = if (checked) selectedUserIds + uid else selectedUserIds - uid
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 1. Direct File Upload from Device Storage (.m3u / .ts / .m3u8 / .mp4)
                    Button(
                        onClick = {
                            val mimeTypes = if (selectedTarget == "m3u_private") {
                                arrayOf("*/*", "video/*", "audio/x-mpegurl", "application/vnd.apple.mpegurl", "video/mp4", "video/mp2t")
                            } else {
                                arrayOf("*/*", "audio/x-mpegurl", "application/x-mpegurl", "text/plain")
                            }
                            filePickerLauncher.launch(mimeTypes)
                        },
                        enabled = !isSavingOrUploading,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryAccent),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (selectedTarget == "m3u_private")
                                "اختيار ورفع ملف (.m3u / .ts / .m3u8 / .mp4)"
                            else
                                "اختيار ورفع ملف (.m3u)",
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            fontSize = 13.sp
                        )
                    }

                    if (isSavingOrUploading && uploadBytesText.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = { (uploadProgressPct / 100f).coerceIn(0f, 1f) },
                                color = primaryAccent,
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                            )
                            Text(uploadBytesText, fontSize = 11.sp, color = primaryAccent, fontFamily = TajawalFontFamily)
                        }
                    }

                    HorizontalDivider(color = border)

                    OutlinedTextField(
                        value = streamUrlInput,
                        onValueChange = { streamUrlInput = it },
                        label = {
                            Text(
                                text = if (selectedTarget == "m3u_private")
                                    "أو رابط مباشر (.m3u / .ts / .m3u8 / .mp4)"
                                else
                                    "أو رابط قائمة M3U مباشر (https://...)",
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.sp
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (privateFileType == "m3u" || selectedTarget != "m3u_private") {
                        OutlinedTextField(
                            value = m3uContentInput,
                            onValueChange = { m3uContentInput = it },
                            label = { Text("أو لصق نص #EXTM3U مباشرة (اختياري)", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                            minLines = 2,
                            maxLines = 5,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (streamUrlInput.isBlank() && m3uContentInput.isBlank()) {
                                Toast.makeText(context, "أدخل رابط البث أو نص M3U أولاً", Toast.LENGTH_SHORT).show()
                                return@OutlinedButton
                            }
                            isSavingOrUploading = true
                            val resolvedType = if (selectedTarget == "m3u_private") privateFileType else "m3u"
                            AdminApiClient.saveRoomMediaSource(
                                context = context,
                                targetRoom = selectedTarget,
                                title = titleInput.ifBlank {
                                    when (selectedTarget) {
                                        "movies" -> "قائمة أفلام M3U"
                                        "tv" -> "قائمة قنوات M3U"
                                        else -> "بث خاص ${resolvedType.uppercase()}"
                                    }
                                },
                                fileType = resolvedType,
                                streamUrl = streamUrlInput,
                                m3uContent = m3uContentInput,
                                invitedUserIds = invitedListForSubmit
                            ) { ok, _, err ->
                                isSavingOrUploading = false
                                if (ok) {
                                    titleInput = ""
                                    streamUrlInput = ""
                                    m3uContentInput = ""
                                    Toast.makeText(context, "تم الحفظ وتحديث الغرفة بنجاح", Toast.LENGTH_SHORT).show()
                                    reloadMedia()
                                } else {
                                    Toast.makeText(context, err ?: "فشل حفظ المصدر", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        enabled = !isSavingOrUploading,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, primaryAccent),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "حفظ وتفعيل في الغرفة",
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = primaryAccent
                        )
                    }
                }
            }
        }

        // Saved Items List Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الملفات والروابط النشطة (${mediaItems.size})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
                if (isLoading) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = primaryAccent, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (mediaItems.isEmpty() && !isLoading) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "لم تتم إضافة ملفات أو روابط لهذا القسم بعد",
                            fontSize = 13.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
            }
        } else {
            items(mediaItems, key = { it.id }) { item ->
                val typeColor = when (item.fileType.lowercase()) {
                    "mp4" -> CommandGold
                    "ts" -> CommandRose
                    "m3u8" -> CommandCyan
                    else -> primaryAccent
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = typeColor.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, typeColor.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = item.fileType.uppercase(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = typeColor,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                                Text(
                                    text = item.title.ifBlank { "ملف بث" },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (item.streamUrl.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("url", item.streamUrl))
                                            Toast.makeText(context, "تم نسخ الرابط", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ", tint = CommandCyan, modifier = Modifier.size(17.dp))
                                    }
                                }
                                IconButton(
                                    onClick = { deletingItem = item },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        if (item.streamUrl.isNotBlank()) {
                            Text(
                                text = item.streamUrl,
                                fontSize = 11.sp,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val infoParts = buildList {
                                if (item.itemsCount > 0) add("${item.itemsCount} عنصر")
                                if (item.fileSize > 0L) add(formatByteSize(item.fileSize))
                                if (item.targetRoom == "m3u_private") {
                                    add(
                                        if (item.invitedUserIds.contains("*") || item.invitedUserIds.isEmpty())
                                            "الجميع"
                                        else
                                            "${item.invitedUserIds.size} حساب"
                                    )
                                }
                            }.joinToString(" • ")
                            Text(
                                text = infoParts.ifBlank { item.sourceType },
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent
                            )
                            Text(
                                text = formatTimestampArabic(item.updatedAt.takeIf { it > 0L } ?: item.createdAt),
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }
                }
            }
        }
    }

    deletingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deletingItem = null },
            containerColor = panel,
            title = {
                Text("حذف مصدر البث", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = textPrimary)
            },
            text = {
                Text("هل تريد حذف \"${item.title}\" نهائياً؟", fontFamily = TajawalFontFamily, color = textMuted)
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = item.id
                        deletingItem = null
                        AdminApiClient.deleteRoomMedia(context, id) { ok, err ->
                            if (ok) {
                                Toast.makeText(context, "تم الحذف بنجاح", Toast.LENGTH_SHORT).show()
                                reloadMedia()
                            } else {
                                Toast.makeText(context, err ?: "فشل الحذف", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CommandRose)
                ) {
                    Text("حذف", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingItem = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = textMuted)
                }
            }
        )
    }
}
