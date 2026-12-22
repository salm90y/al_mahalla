package com.almahala.admin.ui.compose

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.almahala.admin.model.AdminPs1GameItem
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient

@Composable
fun AdminPs1GamesTab(
    isDark: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    val categories = remember { listOf("كلاسيك", "أكشن", "قتال", "رياضة", "مغامرات", "سباق") }

    var games by remember { mutableStateOf<List<AdminPs1GameItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    var titleInput by remember { mutableStateOf("") }
    var descInput by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("كلاسيك") }

    var selectedCoverUri by remember { mutableStateOf<Uri?>(null) }
    var selectedCoverName by remember { mutableStateOf("") }
    var coverUrlInput by remember { mutableStateOf("") }

    var selectedRomUri by remember { mutableStateOf<Uri?>(null) }
    var selectedRomName by remember { mutableStateOf("") }
    var selectedRomSize by remember { mutableStateOf(0L) }
    var romUrlInput by remember { mutableStateOf("") }

    var isPublishing by remember { mutableStateOf(false) }
    var progressPct by remember { mutableStateOf(0) }
    var progressSent by remember { mutableStateOf(0L) }
    var progressTotal by remember { mutableStateOf(0L) }
    var progressStage by remember { mutableStateOf("") }

    var deletingGame by remember { mutableStateOf<AdminPs1GameItem?>(null) }

    fun reloadGames() {
        isLoading = true
        AdminApiClient.fetchPs1Games(context) { ok, list, err ->
            isLoading = false
            if (ok) {
                games = list
            } else if (!err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) { reloadGames() }

    val coverPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedCoverUri = uri
            val (name, _) = AdminApiClient.inspectPickedFileNameAndSize(context, uri)
            selectedCoverName = name
            coverUrlInput = ""
        }
    }

    val romPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedRomUri = uri
            val (name, size) = AdminApiClient.inspectPickedFileNameAndSize(context, uri)
            selectedRomName = name
            selectedRomSize = size
            romUrlInput = ""
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "رجوع", tint = textPrimary)
                    }
                    Column {
                        Text(
                            text = "إدارة ألعاب PS1",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "الألعاب المضافة هنا تظهر فوراً في زر «تحميل ألعاب» بالتطبيق الرئيسي",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
                IconButton(onClick = { reloadGames() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = primaryAccent)
                }
            }
        }

        // Add / Upload game card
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = primaryAccent)
                        Text("إضافة ونشر لعبة جديدة", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    }

                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("اسم اللعبة", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = descInput,
                        onValueChange = { descInput = it },
                        label = { Text("وصف مختصر (اختياري)", fontFamily = TajawalFontFamily) },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(categories) { cat ->
                            val selected = selectedCategory == cat
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) primaryAccent.copy(alpha = 0.2f) else elevated,
                                border = BorderStroke(1.dp, if (selected) primaryAccent else border),
                                modifier = Modifier.clickable { selectedCategory = cat }
                            ) {
                                Text(
                                    text = cat,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontFamily = TajawalFontFamily,
                                    color = if (selected) primaryAccent else textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = border)

                    // Cover image section
                    Text("صورة غلاف اللعبة", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { coverPicker.launch(arrayOf("image/*")) },
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isPublishing
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (selectedCoverUri != null) "تغيير الصورة" else "اختيار من المعرض", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                        if (selectedCoverUri != null) {
                            Text(
                                text = selectedCoverName,
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (selectedCoverUri == null) {
                        OutlinedTextField(
                            value = coverUrlInput,
                            onValueChange = { coverUrlInput = it },
                            label = { Text("أو رابط مباشر لصورة الغلاف (اختياري)", fontFamily = TajawalFontFamily) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider(color = border)

                    // ROM file OR direct URL
                    Text("ملف اللعبة (.bin / .iso / .chd / .pbp / .img)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { romPicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isPublishing
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (selectedRomUri != null) "تغيير ملف ROM" else "رفع ملف من الجهاز", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                        if (selectedRomUri != null) {
                            Text(
                                text = "$selectedRomName (${formatByteSize(selectedRomSize)})",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (selectedRomUri == null) {
                        OutlinedTextField(
                            value = romUrlInput,
                            onValueChange = { romUrlInput = it },
                            label = { Text("أو رابط تحميل مباشر لملف اللعبة", fontFamily = TajawalFontFamily) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        TextButton(
                            onClick = {
                                selectedRomUri = null
                                selectedRomName = ""
                                selectedRomSize = 0L
                            },
                            enabled = !isPublishing
                        ) {
                            Text("إلغاء الملف المحدد واستخدام رابط مباشر", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = CommandRose)
                        }
                    }

                    if (isPublishing) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (progressTotal > 0L) "$progressStage $progressPct% (${formatByteSize(progressSent)} / ${formatByteSize(progressTotal)})" else "$progressStage $progressPct%",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                fontWeight = FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = (progressPct / 100f).coerceIn(0f, 1f),
                                color = primaryAccent,
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (titleInput.isBlank()) {
                                Toast.makeText(context, "يرجى إدخال اسم اللعبة", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (selectedRomUri == null && romUrlInput.isBlank()) {
                                Toast.makeText(context, "يرجى اختيار ملف اللعبة أو إدخال رابط مباشر", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isPublishing = true
                            progressPct = 0
                            progressSent = 0L
                            progressTotal = selectedRomSize
                            progressStage = "جاري تجهيز النشر..."
                            AdminApiClient.publishPs1Game(
                                context = context,
                                title = titleInput,
                                description = descInput,
                                category = selectedCategory,
                                coverUri = selectedCoverUri,
                                coverUrlInput = coverUrlInput,
                                romUri = selectedRomUri,
                                romUrlInput = romUrlInput,
                                onProgress = { pct, sent, total, stage ->
                                    progressPct = pct
                                    progressSent = sent
                                    progressTotal = total
                                    progressStage = stage
                                },
                                callback = { ok, _, err ->
                                    isPublishing = false
                                    if (ok) {
                                        Toast.makeText(context, "تم نشر اللعبة بنجاح وتظهر الآن في التطبيق الرئيسي", Toast.LENGTH_LONG).show()
                                        titleInput = ""
                                        descInput = ""
                                        selectedCoverUri = null
                                        selectedCoverName = ""
                                        coverUrlInput = ""
                                        selectedRomUri = null
                                        selectedRomName = ""
                                        selectedRomSize = 0L
                                        romUrlInput = ""
                                        reloadGames()
                                    } else {
                                        Toast.makeText(context, err ?: "فشل نشر اللعبة", Toast.LENGTH_LONG).show()
                                    }
                                }
                            )
                        },
                        enabled = !isPublishing,
                        colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isPublishing) "جاري النشر ($progressPct%)..." else "إضافة ونشر اللعبة الآن",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Published list header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الألعاب المنشورة (${games.size})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = primaryAccent)
                }
            }
        }

        if (games.isEmpty() && !isLoading) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "لا توجد ألعاب منشورة بعد. استخدم النموذج أعلاه لإضافة أول لعبة PS1.",
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(games, key = { it.id }) { game ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(elevated),
                            contentAlignment = Alignment.Center
                        ) {
                            if (game.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = game.coverUrl,
                                    contentDescription = game.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.SportsEsports, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(28.dp))
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = game.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${game.category} • ${if (game.romKey.isNotBlank()) "مخزن R2" else "رابط مباشر"} • ${if (game.fileSize > 0L) formatByteSize(game.fileSize) else "حجم غير محدد"}",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatTimestampArabic(game.createdAt),
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }

                        IconButton(onClick = { deletingGame = game }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = CommandRose)
                        }
                    }
                }
            }
        }
    }

    deletingGame?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGame = null },
            title = { Text("حذف لعبة PS1", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
            text = { Text("هل تريد حذف «${target.title}» من قائمة التحميل وملفات السيرفر؟", fontFamily = TajawalFontFamily) },
            confirmButton = {
                TextButton(onClick = {
                    AdminApiClient.deletePs1Game(context, target.id) { ok, err ->
                        if (ok) {
                            Toast.makeText(context, "تم حذف اللعبة بنجاح", Toast.LENGTH_SHORT).show()
                            reloadGames()
                        } else {
                            Toast.makeText(context, err ?: "تعذر حذف اللعبة", Toast.LENGTH_SHORT).show()
                        }
                    }
                    deletingGame = null
                }) {
                    Text("حذف", color = CommandRose, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingGame = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }
}
