package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import android.view.TextureView
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserProfile
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.delay
import java.net.URLEncoder

data class ParsedM3uChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String = "",
    val groupTitle: String = "عام"
)

private data class M3uRoomMember(
    val id: String,
    val name: String,
    val role: String = "مشاهد",
    val hasCamera: Boolean = false,
    val isSpeaking: Boolean = false
)

fun parseM3uContent(raw: String): List<ParsedM3uChannel> {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val result = mutableListOf<ParsedM3uChannel>()
    var pendingName = ""
    var pendingLogo = ""
    var pendingGroup = "عام"
    var index = 0

    for (line in lines) {
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            val commaIdx = line.lastIndexOf(',')
            pendingName = if (commaIdx != -1 && commaIdx + 1 < line.length) {
                line.substring(commaIdx + 1).trim()
            } else {
                ""
            }
            val logoMatch = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
            pendingLogo = logoMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val groupMatch = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
            pendingGroup = groupMatch?.groupValues?.getOrNull(1)?.trim()?.ifBlank { "عام" } ?: "عام"
        } else if (!line.startsWith("#")) {
            if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                index++
                val cleanName = pendingName.ifBlank {
                    line.substringAfterLast('/').substringBefore('?').ifBlank { "قناة $index" }
                }
                result.add(
                    ParsedM3uChannel(
                        id = "ch_$index",
                        name = cleanName,
                        streamUrl = line,
                        logoUrl = pendingLogo,
                        groupTitle = pendingGroup
                    )
                )
            }
            pendingName = ""
            pendingLogo = ""
            pendingGroup = "عام"
        }
    }
    return result
}

private fun escapeJsString(str: String): String {
    return str.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\"", "\\\"")
        .replace("\n", "")
        .replace("\r", "")
}

private fun looksLikeDirectVideoStream(url: String): Boolean {
    val clean = url.trim().lowercase().substringBefore('?').substringBefore('#')
    return clean.endsWith(".m3u8") ||
        clean.endsWith(".mp4") ||
        clean.endsWith(".mkv") ||
        clean.endsWith(".ts") ||
        clean.endsWith(".flv") ||
        clean.endsWith(".aac") ||
        clean.endsWith(".mp3") ||
        url.contains("output=hls", ignoreCase = true) ||
        url.contains("/live/", ignoreCase = true) && !url.contains("get.php", ignoreCase = true)
}

private fun buildWorkerProxyUrl(context: Context, rawUrl: String): String {
    val base = CloudflareClient.getBaseUrl(context).trimEnd('/')
    val encoded = try {
        URLEncoder.encode(rawUrl.trim(), "UTF-8")
    } catch (_: Exception) {
        rawUrl.trim()
    }
    return "$base/api/tv/stream/proxy?url=$encoded"
}

/**
 * Dialog displaying ALL registered accounts in the app so the admin can search,
 * select/unselect multiple users, and grant them access to an M3U room.
 */
@Composable
fun RegisteredAccountsPickerDialog(
    initialSelectedIds: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputBg = if (isDark) DarkBg else Color(0xFFF1F5F9)
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.35f) else Color(0xFFEFF6FF)
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    val currentUserId = remember { CloudflareClient.getCurrentUserId(context).trim().lowercase() }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val allUsers = remember { mutableStateListOf<UserProfile>() }
    val selectedIds = remember {
        mutableStateListOf<String>().apply {
            addAll(initialSelectedIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
        }
    }

    fun loadUsers() {
        isLoading = true
        loadError = null
        CloudflareClient.getAllUsers(context) { ok, list ->
            isLoading = false
            if (ok && list != null) {
                allUsers.clear()
                allUsers.addAll(
                    list.filter { u ->
                        val idLower = u.id.trim().lowercase()
                        idLower.isNotEmpty() && idLower != currentUserId
                    }
                )
            } else {
                loadError = "تعذر تحميل قائمة الحسابات المسجلة"
            }
        }
    }

    LaunchedEffect(Unit) {
        loadUsers()
    }

    val filteredUsers = remember(searchQuery, allUsers.toList()) {
        val q = searchQuery.trim()
        if (q.isEmpty()) allUsers.toList()
        else allUsers.filter {
            it.fullName.contains(q, true) ||
                it.username.contains(q, true) ||
                it.email.contains(q, true) ||
                it.id.contains(q, true)
        }
    }

    fun isUserSelected(u: UserProfile): Boolean {
        val aliases = listOf(u.id, u.username, u.email).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return selectedIds.any { s -> aliases.contains(s.trim().lowercase()) }
    }

    fun toggleUser(u: UserProfile) {
        val aliases = listOf(u.id, u.username, u.email).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val currentlySelected = isUserSelected(u)
        if (currentlySelected) {
            selectedIds.removeAll { s -> aliases.contains(s.trim().lowercase()) }
        } else {
            val canonicalId = u.id.ifBlank { u.username }.trim()
            if (canonicalId.isNotEmpty()) selectedIds.add(canonicalId)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = surfaceBg,
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .heightIn(min = 340.dp, max = 580.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "إضافة حسابات للغرفة",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "اختر من الحسابات المسجلة لتظهر الغرفة لديهم",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = primarySoft
                        ) {
                            Text(
                                text = "${selectedIds.size} محدد",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = primaryBlue,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                "ابحث بالاسم أو اسم المستخدم...",
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.sp,
                                color = textSecondary
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = textSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textPrimary,
                            unfocusedTextColor = textPrimary,
                            focusedBorderColor = primaryBlue,
                            unfocusedBorderColor = borderColor,
                            focusedContainerColor = inputBg,
                            unfocusedContainerColor = inputBg
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        when {
                            isLoading -> {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = primaryBlue)
                                }
                            }
                            loadError != null -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(loadError.orEmpty(), fontFamily = TajawalFontFamily, fontSize = 13.sp, color = textSecondary)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedButton(onClick = { loadUsers() }, shape = RoundedCornerShape(10.dp)) {
                                        Text("إعادة المحاولة", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                                    }
                                }
                            }
                            filteredUsers.isEmpty() -> {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "لا توجد حسابات مطابقة",
                                        fontFamily = TajawalFontFamily,
                                        fontSize = 13.sp,
                                        color = textSecondary
                                    )
                                }
                            }
                            else -> {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    items(filteredUsers, key = { it.id.ifBlank { it.username } }) { user ->
                                        val selected = isUserSelected(user)
                                        val displayName = user.fullName.ifBlank { user.username }.ifBlank { user.id }
                                        Surface(
                                            onClick = { toggleUser(user) },
                                            shape = RoundedCornerShape(13.dp),
                                            color = if (selected) primarySoft else subtleBg,
                                            border = BorderStroke(1.dp, if (selected) primaryBlue else borderColor),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(CircleShape)
                                                        .background(primaryBlue.copy(alpha = 0.16f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (user.avatarUrl.isNotBlank()) {
                                                        AsyncImage(
                                                            model = user.avatarUrl,
                                                            contentDescription = displayName,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    } else {
                                                        Text(
                                                            text = displayName.firstOrNull()?.uppercase() ?: "U",
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = primaryBlue
                                                        )
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = displayName,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "@${user.username.ifBlank { user.id }}",
                                                        fontSize = 11.sp,
                                                        color = textSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Checkbox(
                                                    checked = selected,
                                                    onCheckedChange = { toggleUser(user) },
                                                    colors = CheckboxDefaults.colors(checkedColor = primaryBlue)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier
                                .weight(0.8f)
                                .height(42.dp)
                        ) {
                            Text("إلغاء", fontFamily = TajawalFontFamily, fontSize = 13.sp, color = textSecondary)
                        }
                        Button(
                            onClick = { onConfirm(selectedIds.toList()) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                            modifier = Modifier
                                .weight(1.2f)
                                .height(42.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "حفظ (${selectedIds.size})",
                                fontFamily = TajawalFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * M3U Lobby & Room Creation Screen:
 * Shown first when opening M3U from RoomsScreen.
 * - Admins create a new M3U room, select registered accounts to invite, and enter the room.
 * - Invited users see rooms shared with them by the admin and can enter directly.
 */
@Composable
fun M3uLobbyScreen(
    onBack: () -> Unit,
    onEnterRoom: (CloudflareClient.M3uRoomItem) -> Unit
) {
    val context = LocalContext.current
    val isAdmin = remember { AppSettingsManager.isCurrentUserAdminOrManager(context) }

    val isDark = isAppInDarkTheme()
    val screenBg = getAppScreenBackground()
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputBg = if (isDark) DarkBg else Color(0xFFF4F7FB)
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.35f) else Color(0xFFEFF6FF)
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    var roomTitleInput by remember { mutableStateOf("") }
    var streamUrlInput by remember { mutableStateOf("") }
    val selectedMemberIds = remember { mutableStateListOf<String>() }
    var showCreateMembersDialog by remember { mutableStateOf(false) }

    var editingRoomForMembers by remember { mutableStateOf<CloudflareClient.M3uRoomItem?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var isLoadingRooms by remember { mutableStateOf(true) }
    val rooms = remember { mutableStateListOf<CloudflareClient.M3uRoomItem>() }

    fun refreshRooms() {
        isLoadingRooms = true
        CloudflareClient.fetchAccessibleM3uRooms(context) { list ->
            isLoadingRooms = false
            rooms.clear()
            rooms.addAll(list)
        }
    }

    LaunchedEffect(Unit) {
        refreshRooms()
    }

    fun handleCreateAndEnter() {
        if (!isAdmin) return
        val title = roomTitleInput.trim().ifBlank { "غرفة المشاهدة الخاصة" }
        val streamUrl = streamUrlInput.trim()
        isCreating = true
        CloudflareClient.createM3uRoom(
            context = context,
            title = title,
            streamUrl = streamUrl,
            m3uContent = "",
            invitedUserIds = selectedMemberIds.toList()
        ) { ok, room, err ->
            isCreating = false
            if (ok && room != null) {
                rooms.add(0, room)
                Toast.makeText(context, "تم إنشاء الغرفة بنجاح", Toast.LENGTH_SHORT).show()
                onEnterRoom(room)
            } else {
                Toast.makeText(context, err ?: "تعذر إنشاء غرفة المشاهدة الخاصة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg),
            containerColor = screenBg,
            topBar = {
                Surface(
                    color = surfaceBg,
                    shadowElevation = 1.dp,
                    border = BorderStroke(0.6.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "غرفة المشاهدة الخاصة",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                onClick = { refreshRooms() },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDark) DarkSurface else Color(0xFFEEF5FF),
                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = primaryBlue, modifier = Modifier.size(15.dp))
                                }
                            }
                            Surface(
                                onClick = onBack,
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDark) DarkSurface else Color(0xFFEEF5FF),
                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.ArrowForward, contentDescription = "رجوع", tint = primaryBlue, modifier = Modifier.size(15.dp))
                                }
                            }
                    }
                }
            }
            }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isAdmin) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = surfaceBg,
                            border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.25f)),
                            shadowElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(primarySoft),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(20.dp))
                                    }
                                    Column {
                                        Text(
                                            text = "إنشاء غرفة المشاهدة الخاصة جديدة",
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                        Text(
                                            text = "تظهر الغرفة للحسابات التي تحددها فقط",
                                            fontSize = 11.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = textSecondary
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = roomTitleInput,
                                    onValueChange = { roomTitleInput = it },
                                    placeholder = {
                                        Text("اسم الغرفة (مثال: قنوات المباريات)", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Tv, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary,
                                        unfocusedTextColor = textPrimary,
                                        focusedBorderColor = primaryBlue,
                                        unfocusedBorderColor = borderColor,
                                        focusedContainerColor = inputBg,
                                        unfocusedContainerColor = inputBg
                                    )
                                )

                                OutlinedTextField(
                                    value = streamUrlInput,
                                    onValueChange = { streamUrlInput = it },
                                    placeholder = {
                                        Text("رابط M3U أو M3U8 مباشر (اختياري)", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Link, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                                    },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = {
                                                runCatching {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                    if (clip.isNotBlank()) streamUrlInput = clip.trim()
                                                }
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = primaryBlue, modifier = Modifier.size(16.dp))
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary,
                                        unfocusedTextColor = textPrimary,
                                        focusedBorderColor = primaryBlue,
                                        unfocusedBorderColor = borderColor,
                                        focusedContainerColor = inputBg,
                                        unfocusedContainerColor = inputBg
                                    )
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showCreateMembersDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.45f)),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = primarySoft,
                                            contentColor = primaryBlue
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp)
                                    ) {
                                        Icon(Icons.Default.PersonAdd, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(17.dp))
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = if (selectedMemberIds.isEmpty()) "تحديد الحسابات" else "الحسابات (${selectedMemberIds.size})",
                                            fontFamily = TajawalFontFamily,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }

                                    Button(
                                        onClick = { handleCreateAndEnter() },
                                        enabled = !isCreating,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier
                                            .weight(1.1f)
                                            .height(42.dp)
                                    ) {
                                        if (isCreating) {
                                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
                                        } else {
                                            Icon(Icons.Default.MeetingRoom, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = "إنشاء والدخول",
                                                fontFamily = TajawalFontFamily,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isAdmin) "غرف المشاهدة الخاصة المنشأة (${rooms.size})" else "غرف المشاهدة الخاصة المتاحة لك (${rooms.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                }

                if (isLoadingRooms) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = primaryBlue)
                        }
                    }
                } else if (rooms.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(36.dp))
                                Text(
                                    text = if (isAdmin) "لم يتم إنشاء غرفة مشاهدة خاصة بعد" else "لا توجد غرف مشاهدة خاصة مضافة لحسابك حالياً",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(rooms, key = { it.roomId }) { room ->
                        Surface(
                            onClick = { onEnterRoom(room) },
                            shape = RoundedCornerShape(16.dp),
                            color = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
                            shadowElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(Color(0xFF1E3A8A), Color(0xFF2563EB))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.LiveTv, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = room.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = primarySoft
                                        ) {
                                            Text(
                                                text = room.roomCode,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = primaryBlue,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${room.hostName} • ${room.invitedUserIds.size} حساب مضاف",
                                        fontSize = 11.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (isAdmin) {
                                    IconButton(
                                        onClick = { editingRoomForMembers = room },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.PersonAdd, contentDescription = "إضافة حسابات", tint = primaryBlue, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            CloudflareClient.deleteM3uRoom(context, room.roomId) { ok ->
                                                if (ok) {
                                                    rooms.removeAll { it.roomId == room.roomId }
                                                    Toast.makeText(context, "تم حذف الغرفة", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                                    }
                                }

                                Surface(
                                    onClick = { onEnterRoom(room) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = primaryBlue,
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 12.dp)
                                    ) {
                                        Text(
                                            text = "دخول",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateMembersDialog) {
        RegisteredAccountsPickerDialog(
            initialSelectedIds = selectedMemberIds.toList(),
            onDismiss = { showCreateMembersDialog = false },
            onConfirm = { picked ->
                selectedMemberIds.clear()
                selectedMemberIds.addAll(picked)
                showCreateMembersDialog = false
            }
        )
    }

    val roomToEditMembers = editingRoomForMembers
    if (roomToEditMembers != null) {
        RegisteredAccountsPickerDialog(
            initialSelectedIds = roomToEditMembers.invitedUserIds,
            onDismiss = { editingRoomForMembers = null },
            onConfirm = { picked ->
                CloudflareClient.updateM3uRoomMembers(context, roomToEditMembers.roomId, picked) { ok, updated ->
                    editingRoomForMembers = null
                    if (ok && updated != null) {
                        val idx = rooms.indexOfFirst { it.roomId == updated.roomId }
                        if (idx >= 0) rooms[idx] = updated
                        Toast.makeText(context, "تم تحديث الحسابات المضافة بنجاح", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "تعذر تحديث الحسابات", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }
}

/**
 * Multi-engine M3U video player:
 * Stage 0: Media3 ExoPlayer (HLS + MPEG-TS + Progressive) + TextureView playing direct URL with VLC User-Agent.
 * Stage 1: Media3 ExoPlayer + TextureView via Worker HTTPS proxy (/api/tv/stream/proxy).
 * Stage 2: Proxied WebView + hls.js loaded over HTTPS Worker proxy (eliminates CORS & HTTP mixed-content blocks).
 * Includes a video-frame watchdog: if audio starts playing with no rendered video frame / 0x0 video size,
 * it automatically switches to the next playback stage instead of leaving a black screen.
 */
@OptIn(UnstableApi::class)
@Composable
private fun M3uMultiEngineVideoPlayer(
    streamUrl: String,
    isMuted: Boolean,
    isPaused: Boolean,
    reloadToken: Int,
    onBufferingChanged: (Boolean) -> Unit,
    onErrorMessage: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cleanUrl = streamUrl.trim()

    // Fallback engine stage: 0 = ExoPlayer Direct, 1 = ExoPlayer Worker Proxy, 2 = WebView HLS Worker Proxy
    var engineStage by remember(cleanUrl, reloadToken) { mutableIntStateOf(0) }
    var exoPlayerRef by remember { mutableStateOf<ExoPlayer?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var hasRenderedVideoFrame by remember(cleanUrl, engineStage, reloadToken) { mutableStateOf(false) }

    fun adjustAspectRatio(tv: TextureView, vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0 || tv.width <= 0 || tv.height <= 0) return
        val viewWidth = tv.width.toFloat()
        val viewHeight = tv.height.toFloat()
        val videoAspect = vw.toFloat() / vh.toFloat()
        val viewAspect = viewWidth / viewHeight
        val scaleX: Float
        val scaleY: Float
        if (videoAspect > viewAspect) {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        } else {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        tv.setTransform(matrix)
    }

    LaunchedEffect(isMuted, exoPlayerRef, webViewRef, engineStage) {
        val vol = if (isMuted) 0f else 1f
        runCatching { exoPlayerRef?.volume = vol }
        webViewRef?.evaluateJavascript("if (window.toggleM3uMute) toggleM3uMute($isMuted);", null)
    }

    LaunchedEffect(isPaused, exoPlayerRef, webViewRef, engineStage) {
        runCatching {
            exoPlayerRef?.playWhenReady = !isPaused
        }
        webViewRef?.evaluateJavascript("if (window.toggleM3uPlayPause) toggleM3uPlayPause($isPaused);", null)
    }

    // Video-frame watchdog: prevents audio-only black screens on incompatible streams
    LaunchedEffect(cleanUrl, engineStage, reloadToken, exoPlayerRef, hasRenderedVideoFrame) {
        if (cleanUrl.isBlank() || engineStage >= 2 || hasRenderedVideoFrame || exoPlayerRef == null) return@LaunchedEffect
        delay(6500)
        if (!hasRenderedVideoFrame && engineStage < 2) {
            Log.w("M3uRoomScreen", "Video frame watchdog triggered on stage $engineStage (vw=$videoWidth, vh=$videoHeight); advancing engine.")
            engineStage++
        }
    }

    DisposableEffect(cleanUrl, engineStage, reloadToken) {
        if (cleanUrl.isBlank() || engineStage >= 2) {
            onDispose { }
        } else {
            val targetUrl = if (engineStage == 0) cleanUrl else buildWorkerProxyUrl(context, cleanUrl)
            videoWidth = 0
            videoHeight = 0
            hasRenderedVideoFrame = false
            onBufferingChanged(true)
            onErrorMessage(null)

            val player = ExoPlayer.Builder(context).build()
            exoPlayerRef = player
            var released = false

            val listener = object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (released) return
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                        hasRenderedVideoFrame = true
                        textureViewRef?.let { tv -> adjustAspectRatio(tv, videoSize.width, videoSize.height) }
                    }
                }

                override fun onRenderedFirstFrame() {
                    if (released) return
                    hasRenderedVideoFrame = true
                    onBufferingChanged(false)
                    onErrorMessage(null)
                    textureViewRef?.let { tv -> adjustAspectRatio(tv, videoWidth, videoHeight) }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (released) return
                    when (playbackState) {
                        Player.STATE_BUFFERING -> onBufferingChanged(true)
                        Player.STATE_READY -> {
                            onBufferingChanged(false)
                            onErrorMessage(null)
                        }
                        Player.STATE_ENDED -> onBufferingChanged(false)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (released) return
                    onBufferingChanged(false)
                    if (engineStage == 0) {
                        engineStage = 1
                    } else if (engineStage == 1) {
                        engineStage = 2
                    } else {
                        onErrorMessage("تعذر تشغيل رابط البث")
                    }
                }
            }

            try {
                player.addListener(listener)
                player.volume = if (isMuted) 0f else 1f
                player.playWhenReady = !isPaused
                textureViewRef?.let { tv -> player.setVideoTextureView(tv) }

                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent("VLC/3.0.18 LibVLC/3.0.18")
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15000)
                    .setReadTimeoutMs(15000)
                    .setDefaultRequestProperties(mapOf("Accept" to "*/*"))

                val mediaItem = MediaItem.fromUri(Uri.parse(targetUrl))
                val cleanLower = cleanUrl.lowercase()
                val mediaSource = if (
                    cleanLower.contains(".m3u8") ||
                    cleanLower.contains("output=hls")
                ) {
                    HlsMediaSource.Factory(httpFactory)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(mediaItem)
                } else {
                    DefaultMediaSourceFactory(httpFactory).createMediaSource(mediaItem)
                }

                player.setMediaSource(mediaSource)
                player.prepare()
            } catch (_: Throwable) {
                onBufferingChanged(false)
                if (engineStage == 0) engineStage = 1
                else if (engineStage == 1) engineStage = 2
                else onErrorMessage("تعذر تهيئة المشغل لهذا الرابط")
            }

            onDispose {
                released = true
                if (exoPlayerRef == player) exoPlayerRef = null
                runCatching { player.removeListener(listener) }
                runCatching { textureViewRef?.let { tv -> player.clearVideoTextureView(tv) } }
                runCatching { player.release() }
            }
        }
    }

    Box(modifier = modifier.background(Color.Black)) {
        if (cleanUrl.isNotBlank() && engineStage < 2) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        textureViewRef = this
                        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                            adjustAspectRatio(this, videoWidth, videoHeight)
                        }
                        exoPlayerRef?.setVideoTextureView(this)
                    }
                },
                update = { tv ->
                    if (textureViewRef != tv) textureViewRef = tv
                    exoPlayerRef?.setVideoTextureView(tv)
                    adjustAspectRatio(tv, videoWidth, videoHeight)
                },
                onRelease = { tv ->
                    exoPlayerRef?.clearVideoTextureView(tv)
                    if (textureViewRef == tv) textureViewRef = null
                },
                modifier = Modifier.fillMaxSize()
            )
        } else if (cleanUrl.isNotBlank() && engineStage >= 2) {
            val proxiedUrl = remember(cleanUrl) { buildWorkerProxyUrl(context, cleanUrl) }
            val workerOrigin = remember { CloudflareClient.getBaseUrl(context).trimEnd('/') }
            LaunchedEffect(proxiedUrl, reloadToken) {
                onBufferingChanged(true)
                onErrorMessage(null)
                val escaped = escapeJsString(proxiedUrl)
                webViewRef?.evaluateJavascript("if (window.loadM3uStream) loadM3uStream('$escaped');", null)
                delay(1800)
                onBufferingChanged(false)
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest?) {
                                if (request == null) return
                                val res = request.resources ?: emptyArray()
                                val needsAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                                val hasAudio = !needsAudio || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                Log.d("M3uRoomScreen", "[ANDROID-PERM] WebChromeClient.onPermissionRequest res=${res.joinToString()} granted=${hasAudio && hasVideo}")
                                if (hasAudio && hasVideo) request.grant(res) else request.deny()
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                        }
                        val html = """
                            <!DOCTYPE html>
                            <html>
                            <head>
                              <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
                              <style>
                                html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
                                video{width:100%;height:100%;object-fit:contain;background:#000;}
                              </style>
                            </head>
                            <body>
                              <video id="m3u-video" playsinline autoplay controls webkit-playsinline></video>
                              <script src="https://cdn.jsdelivr.net/npm/hls.js@latest"></script>
                              <script src="https://cdn.jsdelivr.net/npm/mpegts.js@1.7.3/dist/mpegts.min.js"></script>
                              <script>
                                var v = document.getElementById('m3u-video');
                                var hls = null;
                                var mpegtsPlayer = null;
                                window.loadM3uStream = function(url) {
                                  if (!url) return;
                                  try {
                                    if (hls) { hls.destroy(); hls = null; }
                                    if (mpegtsPlayer) { mpegtsPlayer.destroy(); mpegtsPlayer = null; }
                                    var cleanUrl = url.toLowerCase().split('?')[0].split('#')[0];
                                    try {
                                      var proxiedTarget = new URL(url).searchParams.get('url');
                                      if (proxiedTarget) cleanUrl = proxiedTarget.toLowerCase().split('?')[0].split('#')[0];
                                    } catch(e) {}
                                    if ((cleanUrl.endsWith('.ts') || cleanUrl.endsWith('.m2ts')) && typeof mpegts !== 'undefined' && mpegts.isSupported()) {
                                      mpegtsPlayer = mpegts.createPlayer({ type: 'mpegts', isLive: true, url: url });
                                      mpegtsPlayer.attachMediaElement(v);
                                      mpegtsPlayer.load();
                                      mpegtsPlayer.play();
                                    } else if (cleanUrl.endsWith('.m3u8') && typeof Hls !== 'undefined' && Hls.isSupported()) {
                                      hls = new Hls({ enableWorker: true, lowLatencyMode: true });
                                      hls.loadSource(url);
                                      hls.attachMedia(v);
                                      hls.on(Hls.Events.MANIFEST_PARSED, function() { v.play().catch(function(){}); });
                                      hls.on(Hls.Events.ERROR, function(e, data) {
                                        if (data && data.fatal) {
                                          v.src = url;
                                          v.load();
                                          v.play().catch(function(){});
                                        }
                                      });
                                    } else {
                                      v.src = url;
                                      v.load();
                                      v.play().catch(function(){});
                                    }
                                  } catch(e) {}
                                };
                                window.toggleM3uMute = function(muted) {
                                  try { v.muted = muted; } catch(e) {}
                                };
                                window.toggleM3uPlayPause = function(paused) {
                                  try { if (paused) v.pause(); else v.play().catch(function(){}); } catch(e) {}
                                };
                                loadM3uStream('${escapeJsString(proxiedUrl)}');
                              </script>
                            </body>
                            </html>
                        """.trimIndent()
                        loadDataWithBaseURL(workerOrigin, html, "text/html", "UTF-8", null)
                        webViewRef = this
                    }
                },
                onRelease = { view ->
                    if (webViewRef == view) webViewRef = null
                    runCatching { view.destroy() }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun M3uRoomScreen(
    roomId: String = RoomNavState.activeRoomId,
    initialStreamUrl: String = RoomNavState.activeStreamUrl,
    roomTitle: String = RoomNavState.activeRoomTitle,
    roomCode: String = RoomNavState.activeRoomCode,
    initialM3uContent: String = RoomNavState.activeM3uContent,
    initialInvitedIds: List<String> = RoomNavState.activeM3uInvitedIds,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isAdmin = remember { AppSettingsManager.isCurrentUserAdminOrManager(context) }
    val isStealthMode = remember { RoomNavState.isStealthMode }
    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context) }
    val zegoRoomId = remember(roomId) { roomId.trim().ifBlank { "m3u_default_room" } }

    val isDark = isAppInDarkTheme()
    val screenBg = getAppScreenBackground()
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputBg = if (isDark) DarkBg else Color(0xFFF4F7FB)
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.35f) else Color(0xFFEFF6FF)
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    var accessVerified by remember { mutableStateOf(isAdmin) }
    var roomPermissionsReady by remember(zegoRoomId) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val roomEntryPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        roomPermissionsReady = true
        try {
            ZegoCallManager.reportRoomPermissionsTelemetry(
                context = context.applicationContext,
                roomId = zegoRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "m3u"
            )
        } catch (_: Throwable) {}
    }
    LaunchedEffect(zegoRoomId) {
        try {
            ZegoCallManager.reportRoomEventTelemetry(
                context = context.applicationContext,
                roomId = zegoRoomId,
                userId = currentUserId,
                userName = currentUserName,
                roomType = "m3u",
                eventTag = "ROOM_ENTER_M3U",
                forceImmediate = true
            )
        } catch (_: Throwable) {}
    }
    LaunchedEffect(zegoRoomId, accessVerified) {
        if (!accessVerified) return@LaunchedEffect
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !hasCam) {
            roomEntryPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CAMERA
                )
            )
        } else {
            roomPermissionsReady = true
        }
    }
    LaunchedEffect(zegoRoomId, accessVerified, roomPermissionsReady) {
        if (!accessVerified || !roomPermissionsReady) return@LaunchedEffect
        try {
            ZegoCallManager.joinWatchParty(
                context = context.applicationContext,
                roomId = zegoRoomId,
                userId = currentUserId,
                userName = currentUserName,
                isStealthMode = isStealthMode,
                roomType = "m3u"
            )
        } catch (_: Throwable) {}
    }
    DisposableEffect(zegoRoomId) {
        onDispose {
            try {
                ZegoCallManager.stopWatchPartyCamera()
                ZegoCallManager.stopPublishingAudio()
                RealVoipEngine.setMute(true)
                ZegoCallManager.endCall(context.applicationContext, zegoRoomId)
                RealVoipEngine.stopVoipSession(context.applicationContext)
            } catch (_: Throwable) {}
        }
    }
    var selectedTab by remember { mutableStateOf(0) } // 0 = Channels & Input, 1 = Saved Playlists
    var playlistTitleInput by remember { mutableStateOf(roomTitle.ifBlank { "" }) }
    var m3uUrlInput by remember { mutableStateOf(initialStreamUrl) }
    var m3uRawInput by remember { mutableStateOf(initialM3uContent) }
    val m3uFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val imported = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("تعذر قراءة الملف")
                if (imported.length > 2_000_000) {
                    throw IllegalArgumentException("حجم ملف M3U أكبر من الحد المسموح (2MB)")
                }
                if (!imported.contains("#EXTM3U", ignoreCase = true) && !imported.contains("#EXTINF", ignoreCase = true)) {
                    throw IllegalArgumentException("الملف المحدد ليس قائمة M3U صالحة")
                }
                m3uRawInput = imported
                m3uUrlInput = ""
                Toast.makeText(context, "تم استيراد ملف M3U بنجاح", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, it.message ?: "تعذر استيراد ملف M3U", Toast.LENGTH_LONG).show()
            }
        }
    }
    var channelSearchQuery by remember { mutableStateOf("") }

    var isLoadingRemote by remember { mutableStateOf(false) }
    var isSavingPlaylist by remember { mutableStateOf(false) }
    var isLoadingPlaylists by remember { mutableStateOf(false) }
    var isBufferingStream by remember { mutableStateOf(false) }
    var playerErrorText by remember { mutableStateOf<String?>(null) }
    var playerReloadToken by remember { mutableIntStateOf(0) }

    var showRoomMembersDialog by remember { mutableStateOf(false) }
    var showDeleteRoomConfirmDialog by remember { mutableStateOf(false) }
    var isDeletingRoom by remember { mutableStateOf(false) }
    val roomInvitedIds = remember {
        mutableStateListOf<String>().apply { addAll(initialInvitedIds) }
    }

    val savedPlaylists = remember { mutableStateListOf<CloudflareClient.AdminM3uPlaylistItem>() }
    val parsedChannels = remember { mutableStateListOf<ParsedM3uChannel>() }
    var activeChannel by remember { mutableStateOf<ParsedM3uChannel?>(null) }
    val liveRoomMembers = remember(roomId) { mutableStateMapOf<String, M3uRoomMember>() }
    val roomChatMessages = remember(roomId) { mutableStateListOf<MoviesChatMessage>() }
    var roomChatDraft by remember { mutableStateOf("") }
    var showRoomChatDialog by remember { mutableStateOf(false) }
    var isRoomCameraActive by remember(roomId) { mutableStateOf(false) }
    var isRoomMicActive by remember(roomId) { mutableStateOf(false) }
    var isRoomFrontCamera by remember(roomId) { mutableStateOf(true) }
    var lastRemoteRoomStream by remember { mutableStateOf("") }
    var isPlayerFullscreen by remember { mutableStateOf(false) }
    var isPlayerMuted by remember { mutableStateOf(false) }
    var isPlayerPaused by remember { mutableStateOf(false) }

    fun applyChannelListAndPlay(channels: List<ParsedM3uChannel>, autoPlayFirst: Boolean = true, syncToServer: Boolean = false) {
        parsedChannels.clear()
        parsedChannels.addAll(channels)
        if (autoPlayFirst && channels.isNotEmpty()) {
            val first = channels.first()
            activeChannel = first
            isPlayerPaused = false
            playerErrorText = null
            if (syncToServer && isAdmin && roomId.isNotBlank()) {
                CloudflareClient.updateM3uRoomStream(
                    context = context,
                    roomId = roomId,
                    streamUrl = first.streamUrl,
                    channelTitle = first.name,
                    m3uContent = m3uRawInput
                )
            }
        }
    }

    fun loadUrlOrRawStream(urlInput: String, rawInput: String, syncToServer: Boolean = true) {
        val url = urlInput.trim()
        val raw = rawInput.trim()

        if (raw.isNotBlank()) {
            val list = parseM3uContent(raw)
            if (list.isEmpty()) {
                if (url.isNotBlank()) {
                    val single = ParsedM3uChannel("direct_${System.currentTimeMillis()}", playlistTitleInput.trim().ifBlank { "بث مباشر" }, url, groupTitle = "بث مباشر")
                    applyChannelListAndPlay(listOf(single), syncToServer = syncToServer)
                } else {
                    Toast.makeText(context, "لم يتم العثور على روابط قنوات صالحة داخل النص", Toast.LENGTH_SHORT).show()
                }
            } else {
                applyChannelListAndPlay(list, syncToServer = syncToServer)
                Toast.makeText(context, "تم تحميل ${list.size} قناة بنجاح", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (url.isBlank()) {
            Toast.makeText(context, "أدخل رابط M3U / M3U8 أو ألصق محتوى القائمة", Toast.LENGTH_SHORT).show()
            return
        }

        if (looksLikeDirectVideoStream(url)) {
            val single = ParsedM3uChannel(
                id = "direct_${System.currentTimeMillis()}",
                name = playlistTitleInput.trim().ifBlank { "بث مباشر M3U8" },
                streamUrl = url,
                groupTitle = "بث مباشر"
            )
            applyChannelListAndPlay(listOf(single), syncToServer = syncToServer)
            return
        }

        if (!isAdmin) {
            val single = ParsedM3uChannel("direct_1", roomTitle.ifBlank { "بث مباشر" }, url, groupTitle = "بث مباشر")
            applyChannelListAndPlay(listOf(single), syncToServer = false)
            return
        }

        isLoadingRemote = true
        CloudflareClient.fetchAdminM3uRemoteContent(context, url) { ok, content ->
            isLoadingRemote = false
            if (ok && content.startsWith("__DIRECT_STREAM__:")) {
                val resolvedUrl = content.removePrefix("__DIRECT_STREAM__:").trim().ifBlank { url }
                val single = ParsedM3uChannel(
                    id = "direct_${System.currentTimeMillis()}",
                    name = playlistTitleInput.trim().ifBlank { "بث مباشر" },
                    streamUrl = resolvedUrl,
                    groupTitle = "بث مباشر"
                )
                applyChannelListAndPlay(listOf(single), syncToServer = syncToServer)
            } else if (ok && content.isNotBlank()) {
                val list = parseM3uContent(content)
                if (list.isNotEmpty()) {
                    m3uRawInput = content
                    applyChannelListAndPlay(list, syncToServer = syncToServer)
                    Toast.makeText(context, "تم تحميل ${list.size} قناة من الرابط", Toast.LENGTH_SHORT).show()
                } else {
                    val fallback = ParsedM3uChannel("direct_1", playlistTitleInput.trim().ifBlank { "قناة مباشرة" }, url, groupTitle = "بث مباشر")
                    applyChannelListAndPlay(listOf(fallback), syncToServer = syncToServer)
                }
            } else {
                // Fallback: treat URL directly as a stream URL rather than failing hard on non-playlist URLs
                val fallback = ParsedM3uChannel("direct_1", playlistTitleInput.trim().ifBlank { "بث مباشر" }, url, groupTitle = "بث مباشر")
                applyChannelListAndPlay(listOf(fallback), syncToServer = syncToServer)
            }
        }
    }

    val roomSyncSocket = remember(roomId) {
        MoviesSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            onMovieChangeReceived = { stream, title, poster ->
                if (stream.isNotBlank()) {
                    lastRemoteRoomStream = stream
                    val existing = parsedChannels.find { it.streamUrl == stream }
                    activeChannel = existing ?: ParsedM3uChannel(
                        id = "room_sync_${stream.hashCode()}",
                        name = title.ifBlank { "بث الغرفة" },
                        streamUrl = stream,
                        logoUrl = poster,
                        groupTitle = "بث متزامن"
                    )
                    isPlayerPaused = false
                    playerErrorText = null
                }
            },
            onPlaybackStateReceived = { playing, _ ->
                isPlayerPaused = !playing
            },
            onChatMessageReceived = { message ->
                if (roomChatMessages.none { it.id == message.id }) roomChatMessages.add(message)
            },
            onStateRequested = { socket ->
                socket.broadcastMemberHello(
                    role = if (isAdmin) "مضيف الغرفة 👑" else "مشاهد",
                    hasCameraActive = isRoomCameraActive,
                    isFrontCamera = isRoomFrontCamera,
                    isTalking = isRoomMicActive
                )
                if (isAdmin) {
                    activeChannel?.let { channel ->
                        socket.broadcastMovieChange(channel.streamUrl, channel.name, channel.logoUrl)
                    }
                }
            },
            onPresenceReceived = { userId, userName, status ->
                if (userId.isNotBlank() && userId != currentUserId && !userId.startsWith("stealth_")) {
                    if (status == "offline" || status == "left") {
                        liveRoomMembers.remove(userId)
                    } else {
                        val old = liveRoomMembers[userId]
                        liveRoomMembers[userId] = (old ?: M3uRoomMember(userId, userName.ifBlank { "مشاهد" })).copy(
                            name = userName.ifBlank { old?.name ?: "مشاهد" }
                        )
                    }
                }
            },
            onVoiceStateReceived = { userId, userName, isTalking ->
                if (userId.isNotBlank() && userId != currentUserId && !userId.startsWith("stealth_")) {
                    val old = liveRoomMembers[userId]
                    liveRoomMembers[userId] = (old ?: M3uRoomMember(userId, userName.ifBlank { "مشاهد" })).copy(
                        name = userName.ifBlank { old?.name ?: "مشاهد" },
                        isSpeaking = isTalking
                    )
                }
            },
            onMemberHelloReceived = { userId, userName, role, hasCam, _, isTalking ->
                if (userId.isNotBlank() && userId != currentUserId && !userId.startsWith("stealth_")) {
                    val old = liveRoomMembers[userId]
                    liveRoomMembers[userId] = M3uRoomMember(
                        id = userId,
                        name = userName.ifBlank { old?.name ?: "مشاهد" },
                        role = role.ifBlank { "مشاهد" },
                        hasCamera = hasCam,
                        isSpeaking = isTalking
                    )
                }
            },
            onRoomClosed = {
                Toast.makeText(context, "تم إغلاق غرفة المشاهدة", Toast.LENGTH_LONG).show()
                onBack()
            }
        )
    }

    LaunchedEffect(accessVerified, roomId) {
        if (!accessVerified || roomId.isBlank()) return@LaunchedEffect
        roomSyncSocket.connect()
        delay(350)
        roomSyncSocket.broadcastMemberHello(
            role = if (isAdmin) "مضيف الغرفة 👑" else "مشاهد",
            hasCameraActive = isRoomCameraActive,
            isFrontCamera = isRoomFrontCamera,
            isTalking = isRoomMicActive
        )
        if (isAdmin) {
            activeChannel?.let { roomSyncSocket.broadcastMovieChange(it.streamUrl, it.name, it.logoUrl) }
        }
    }

    DisposableEffect(roomSyncSocket) {
        onDispose { roomSyncSocket.disconnect() }
    }

    LaunchedEffect(activeChannel?.streamUrl) {
        val stream = activeChannel?.streamUrl.orEmpty()
        if (stream.isBlank()) return@LaunchedEffect
        if (stream == lastRemoteRoomStream) {
            lastRemoteRoomStream = ""
            return@LaunchedEffect
        }
        if (isAdmin && accessVerified) {
            roomSyncSocket.broadcastMovieChange(stream, activeChannel?.name.orEmpty(), activeChannel?.logoUrl.orEmpty())
        }
    }

    fun refreshSavedPlaylists() {
        if (!isAdmin) return
        isLoadingPlaylists = true
        CloudflareClient.fetchAdminM3uPlaylists(context) { list ->
            isLoadingPlaylists = false
            savedPlaylists.clear()
            val privateRoomPlaylists = list.filter {
                it.id.startsWith("private_", ignoreCase = true) ||
                    (!it.id.startsWith("tv_", ignoreCase = true) && !it.id.startsWith("movies_", ignoreCase = true))
            }
            savedPlaylists.addAll(privateRoomPlaylists)
            if (parsedChannels.isEmpty() && activeChannel == null && privateRoomPlaylists.isNotEmpty() && initialStreamUrl.isBlank() && initialM3uContent.isBlank()) {
                val first = privateRoomPlaylists.first()
                val channels = if (first.content.isNotBlank()) {
                    parseM3uContent(first.content)
                } else if (first.url.isNotBlank()) {
                    listOf(ParsedM3uChannel("ch_1", first.name, first.url))
                } else {
                    emptyList()
                }
                if (channels.isNotEmpty()) {
                    parsedChannels.addAll(channels)
                }
            }
        }
    }

    // Initial verification for invited users + auto-load initial stream / content
    LaunchedEffect(roomId, initialStreamUrl, initialM3uContent) {
        if (!isAdmin) {
            CloudflareClient.fetchAccessibleM3uRooms(context) { accessible ->
                val matched = accessible.find { it.roomId == roomId }
                if (matched == null) {
                    Toast.makeText(context, "هذه الغرفة متاحة للحسابات المدعوة أو المدير فقط", Toast.LENGTH_SHORT).show()
                    onBack()
                } else {
                    accessVerified = true
                    roomInvitedIds.clear()
                    roomInvitedIds.addAll(matched.invitedUserIds)
                    val targetUrl = matched.streamUrl.ifBlank { initialStreamUrl }
                    val targetContent = matched.m3uContent.ifBlank { initialM3uContent }
                    if (targetContent.isNotBlank()) {
                        m3uRawInput = targetContent
                        val chs = parseM3uContent(targetContent)
                        if (chs.isNotEmpty()) {
                            val matchCh = chs.find { it.streamUrl == targetUrl } ?: chs.first()
                            parsedChannels.clear()
                            parsedChannels.addAll(chs)
                            activeChannel = matchCh
                        }
                    } else if (targetUrl.isNotBlank()) {
                        val single = ParsedM3uChannel("live_1", matched.title, targetUrl, groupTitle = "بث مباشر")
                        applyChannelListAndPlay(listOf(single), syncToServer = false)
                    }
                }
            }
        } else {
            refreshSavedPlaylists()
            if (initialM3uContent.isNotBlank()) {
                loadUrlOrRawStream(initialStreamUrl, initialM3uContent, syncToServer = false)
            } else if (initialStreamUrl.isNotBlank()) {
                loadUrlOrRawStream(initialStreamUrl, "", syncToServer = true)
            }
        }
    }

    // Live viewer sync loop: if Admin switches channels/links, invited viewers automatically sync
    LaunchedEffect(accessVerified, isAdmin, roomId) {
        if (!accessVerified || isAdmin || roomId.isBlank()) return@LaunchedEffect
        while (true) {
            delay(6000)
            CloudflareClient.fetchAccessibleM3uRooms(context) { list ->
                val updated = list.find { it.roomId == roomId }
                if (updated != null) {
                    val newStream = updated.streamUrl.trim()
                    if (updated.m3uContent.isNotBlank() && updated.m3uContent != m3uRawInput) {
                        m3uRawInput = updated.m3uContent
                        val chs = parseM3uContent(updated.m3uContent)
                        if (chs.isNotEmpty()) {
                            parsedChannels.clear()
                            parsedChannels.addAll(chs)
                        }
                    }
                    if (newStream.isNotBlank() && newStream != activeChannel?.streamUrl) {
                        val existing = parsedChannels.find { it.streamUrl == newStream }
                        activeChannel = existing ?: ParsedM3uChannel("sync_${System.currentTimeMillis()}", updated.title, newStream, groupTitle = "بث مباشر")
                        isPlayerPaused = false
                        playerErrorText = null
                    }
                } else {
                    Toast.makeText(context, "تم حذف وإغلاق الغرفة من قبل الإدارة", Toast.LENGTH_LONG).show()
                    onBack()
                }
            }
        }
    }

    if (!accessVerified) {
        Box(modifier = Modifier.fillMaxSize().background(screenBg), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = primaryBlue)
        }
        return
    }

    val filteredChannels = remember(channelSearchQuery, parsedChannels.toList()) {
        val q = channelSearchQuery.trim()
        if (q.isEmpty()) parsedChannels.toList()
        else parsedChannels.filter {
            it.name.contains(q, ignoreCase = true) || it.groupTitle.contains(q, ignoreCase = true)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg),
            containerColor = screenBg,
            topBar = {
                if (!isPlayerFullscreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = roomTitle.ifBlank { "غرفة المشاهدة الخاصة" },
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (isAdmin && roomId.isNotBlank()) {
                                    Surface(
                                        onClick = { showRoomMembersDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = primarySoft,
                                        border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.25f)),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.PersonAdd, contentDescription = "إضافة حسابات", tint = primaryBlue, modifier = Modifier.size(14.dp))
                                            Text("حسابات (${roomInvitedIds.size})", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryBlue)
                                        }
                                    }
                                    Surface(
                                        onClick = { showDeleteRoomConfirmDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isDark) DarkSurface else Color(0xFFFEF2F2),
                                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFFECACA)),
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "حذف الغرفة", tint = Color(0xFFDC2626), modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                                Surface(
                                    onClick = onBack,
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isDark) DarkSurface else Color(0xFFEEF5FF),
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Default.Logout, contentDescription = "خروج", tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB), modifier = Modifier.size(13.5.dp))
                                        Text("خروج", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E3A8A))
                                    }
                                }
                            }
                        }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // 1. MULTI-ENGINE M3U VIDEO PLAYER
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isPlayerFullscreen) Modifier.fillMaxSize()
                            else Modifier
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .height(212.dp)
                                .clip(RoundedCornerShape(24.dp))
                        )
                        .background(Color.Black)
                        .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp))
                ) {
                    M3uMultiEngineVideoPlayer(
                        streamUrl = activeChannel?.streamUrl.orEmpty(),
                        isMuted = isPlayerMuted,
                        isPaused = isPlayerPaused,
                        reloadToken = playerReloadToken,
                        onBufferingChanged = { isBufferingStream = it },
                        onErrorMessage = { playerErrorText = it },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (activeChannel == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                                    )
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.LiveTv,
                                contentDescription = null,
                                tint = Color(0xFF60A5FA),
                                modifier = Modifier.size(38.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (isAdmin) "اختر قناة أو أضف رابط M3U للتشغيل المباشر" else "بانتظار تشغيل البث من مدير الغرفة",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    } else if (isBufferingStream && playerErrorText == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = Color(0xFF60A5FA), strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                        }
                    } else if (playerErrorText != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.72f)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = playerErrorText.orEmpty(),
                                color = Color.White,
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                onClick = {
                                    playerErrorText = null
                                    playerReloadToken++
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = primaryBlue
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Text("إعادة التشغيل", color = Color.White, fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Overlay player compact action controls
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (activeChannel != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = activeChannel?.name.orEmpty(),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = 160.dp)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                onClick = { isPlayerPaused = !isPlayerPaused },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlayerPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = { isPlayerMuted = !isPlayerMuted },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlayerMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    playerErrorText = null
                                    playerReloadToken++
                                },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "تحديث",
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = { isPlayerFullscreen = !isPlayerFullscreen },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.65f),
                            modifier = Modifier.size(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlayerFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = "تكبير",
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                if (!isPlayerFullscreen) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = surfaceBg,
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("أعضاء الغرفة", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                                Text("${liveRoomMembers.size + 1} متصل الآن", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textSecondary)
                            }
                            if (!isStealthMode) {
                                Surface(
                                    onClick = { showRoomChatDialog = true },
                                    shape = CircleShape,
                                    color = Color(0xFFEFF6FF),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.ChatBubbleOutline, contentDescription = "دردشة الغرفة", tint = Color(0xFF2563EB), modifier = Modifier.size(16.dp))
                                    }
                                }
                                Surface(
                                    onClick = {
                                        val nextMicState = !isRoomMicActive
                                        isRoomMicActive = nextMicState
                                        ZegoCallManager.ensureAudioPublishingAfterPermission(
                                            context = context.applicationContext,
                                            roomId = zegoRoomId,
                                            userId = currentUserId,
                                            muted = !nextMicState
                                        )
                                        ZegoCallManager.setMicrophoneMute(!nextMicState)
                                        RealVoipEngine.setMute(!nextMicState)
                                        roomSyncSocket.broadcastVoiceState(nextMicState)
                                    },
                                    shape = CircleShape,
                                    color = if (isRoomMicActive) Color(0xFFDCFCE7) else Color(0xFFEFF6FF),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (isRoomMicActive) Icons.Default.Mic else Icons.Default.MicOff,
                                            contentDescription = "تشغيل أو كتم المايكروفون",
                                            tint = if (isRoomMicActive) Color(0xFF15803D) else Color(0xFF2563EB),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        val nextCameraState = !isRoomCameraActive
                                        isRoomCameraActive = nextCameraState
                                        if (nextCameraState) {
                                            ZegoCallManager.startWatchPartyCamera(
                                                context = context.applicationContext,
                                                roomId = zegoRoomId,
                                                userId = currentUserId,
                                                isFront = isRoomFrontCamera
                                            )
                                        } else {
                                            ZegoCallManager.stopWatchPartyCamera()
                                        }
                                        roomSyncSocket.broadcastMemberHello(
                                            role = if (isAdmin) "مضيف الغرفة 👑" else "مشاهد",
                                            hasCameraActive = nextCameraState,
                                            isFrontCamera = isRoomFrontCamera,
                                            isTalking = false
                                        )
                                    },
                                    shape = CircleShape,
                                    color = if (isRoomCameraActive) Color(0xFFDCFCE7) else Color(0xFFEFF6FF),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (isRoomCameraActive) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                            contentDescription = "تشغيل أو إيقاف الكاميرا",
                                            tint = if (isRoomCameraActive) Color(0xFF15803D) else Color(0xFF2563EB),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            Surface(shape = CircleShape, color = Color(0xFF2563EB).copy(alpha = 0.12f), modifier = Modifier.size(30.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(currentUserName.take(1).ifBlank { "أ" }, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                                }
                            }
                            liveRoomMembers.values.take(5).forEach { member ->
                                Surface(shape = CircleShape, color = if (member.isSpeaking) Color(0xFFDCFCE7) else Color(0xFFEFF6FF), modifier = Modifier.size(30.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(member.name.take(1).ifBlank { "م" }, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1D4ED8))
                                    }
                                }
                            }
                            if (liveRoomMembers.size > 5) {
                                Text("+${liveRoomMembers.size - 5}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = primaryBlue)
                            }
                        }
                    }
                }

                if (!isPlayerFullscreen && (isRoomCameraActive || liveRoomMembers.values.any { it.hasCamera })) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isRoomCameraActive) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .width(116.dp)
                                        .height(142.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.Black)
                                        .border(1.dp, primaryBlue.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                ) {
                                    AndroidView(
                                        factory = { ctx -> TextureView(ctx).also { ZegoCallManager.attachWatchPartyLocalView(it) } },
                                        update = { ZegoCallManager.attachWatchPartyLocalView(it) },
                                        onRelease = { ZegoCallManager.attachWatchPartyLocalView(null) },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Text(currentUserName, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1)
                            }
                        }
                        liveRoomMembers.values.filter { it.hasCamera }.take(5).forEach { member ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .width(116.dp)
                                        .height(142.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.Black)
                                        .border(1.dp, borderColor, RoundedCornerShape(16.dp))
                                ) {
                                    AndroidView(
                                        factory = { ctx -> TextureView(ctx).also { ZegoCallManager.attachWatchPartyRemoteView(member.id, it) } },
                                        update = { ZegoCallManager.attachWatchPartyRemoteView(member.id, it) },
                                        onRelease = { ZegoCallManager.attachWatchPartyRemoteView(member.id, null) },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Text(member.name, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1)
                            }
                        }
                    }
                }

                if (!isPlayerFullscreen) {
                    if (isAdmin) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("القنوات وإضافة M3U", "القوائم المحفوظة (${savedPlaylists.size})").forEachIndexed { idx, label ->
                                val selected = selectedTab == idx
                                Surface(
                                    onClick = { selectedTab = idx },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) primaryBlue else surfaceBg,
                                    border = BorderStroke(1.dp, if (selected) primaryBlue else borderColor),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = if (selected) Color.White else textPrimary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!isAdmin || selectedTab == 0) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isAdmin) {
                                item {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = surfaceBg,
                                        border = BorderStroke(1.dp, borderColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = playlistTitleInput,
                                                onValueChange = { playlistTitleInput = it },
                                                placeholder = {
                                                    Text("اسم القائمة (مثال: قنوات رياضية)", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(11.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = textPrimary,
                                                    unfocusedTextColor = textPrimary,
                                                    focusedBorderColor = primaryBlue,
                                                    unfocusedBorderColor = borderColor,
                                                    focusedContainerColor = inputBg,
                                                    unfocusedContainerColor = inputBg
                                                )
                                            )

                                            OutlinedTextField(
                                                value = m3uUrlInput,
                                                onValueChange = { m3uUrlInput = it },
                                                placeholder = {
                                                    Text("رابط ملف M3U أو رابط بث مباشر M3U8", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                                },
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = {
                                                            runCatching {
                                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                                if (clip.isNotBlank()) m3uUrlInput = clip.trim()
                                                            }
                                                        },
                                                        modifier = Modifier.size(30.dp)
                                                    ) {
                                                        Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = primaryBlue, modifier = Modifier.size(16.dp))
                                                    }
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(11.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = textPrimary,
                                                    unfocusedTextColor = textPrimary,
                                                    focusedBorderColor = primaryBlue,
                                                    unfocusedBorderColor = borderColor,
                                                    focusedContainerColor = inputBg,
                                                    unfocusedContainerColor = inputBg
                                                )
                                            )

                                            OutlinedButton(
                                                onClick = { m3uFilePicker.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*")) },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                                Spacer(Modifier.width(7.dp))
                                                Text("استيراد ملف M3U من الجهاز", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                                            }

                                            OutlinedTextField(
                                                value = m3uRawInput,
                                                onValueChange = { m3uRawInput = it },
                                                placeholder = {
                                                    Text("أو ألصق نص #EXTM3U الكامل هنا...", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                                },
                                                minLines = 2,
                                                maxLines = 4,
                                                shape = RoundedCornerShape(11.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = textPrimary,
                                                    unfocusedTextColor = textPrimary,
                                                    focusedBorderColor = primaryBlue,
                                                    unfocusedBorderColor = borderColor,
                                                    focusedContainerColor = inputBg,
                                                    unfocusedContainerColor = inputBg
                                                )
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = { loadUrlOrRawStream(m3uUrlInput, m3uRawInput, syncToServer = true) },
                                                    enabled = !isLoadingRemote,
                                                    shape = RoundedCornerShape(11.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(38.dp)
                                                ) {
                                                    if (isLoadingRemote) {
                                                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                                    } else {
                                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("تشغيل القنوات", fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                    }
                                                }

                                                OutlinedButton(
                                                    onClick = {
                                                        val raw = m3uRawInput.trim()
                                                        val url = m3uUrlInput.trim()
                                                        if (raw.isBlank() && url.isBlank()) {
                                                            Toast.makeText(context, "أضف رابطاً أو نص M3U للحفظ", Toast.LENGTH_SHORT).show()
                                                            return@OutlinedButton
                                                        }
                                                        isSavingPlaylist = true
                                                        val title = playlistTitleInput.trim().ifBlank { "قائمة M3U" }
                                                        val count = if (raw.isNotBlank()) parseM3uContent(raw).size else if (url.isNotBlank()) 1 else 0
                                                        CloudflareClient.saveAdminM3uPlaylist(
                                                            context = context,
                                                            name = title,
                                                            url = url,
                                                            content = raw,
                                                            channelCount = count
                                                        ) { ok, item ->
                                                            isSavingPlaylist = false
                                                            if (ok && item != null) {
                                                                savedPlaylists.add(0, item)
                                                                Toast.makeText(context, "تم حفظ القائمة في السيرفر", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                Toast.makeText(context, "فشل حفظ القائمة", Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    },
                                                    enabled = !isSavingPlaylist,
                                                    shape = RoundedCornerShape(11.dp),
                                                    border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.4f)),
                                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = primarySoft, contentColor = primaryBlue),
                                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                                    modifier = Modifier
                                                        .weight(0.85f)
                                                        .height(38.dp)
                                                ) {
                                                    if (isSavingPlaylist) {
                                                        CircularProgressIndicator(color = primaryBlue, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                                                    } else {
                                                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(16.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("حفظ", fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (parsedChannels.isNotEmpty()) {
                                item {
                                    OutlinedTextField(
                                        value = channelSearchQuery,
                                        onValueChange = { channelSearchQuery = it },
                                        placeholder = {
                                            Text("ابحث داخل ${parsedChannels.size} قناة...", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Search, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                                        },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = textPrimary,
                                            unfocusedTextColor = textPrimary,
                                            focusedBorderColor = primaryBlue,
                                            unfocusedBorderColor = borderColor,
                                            focusedContainerColor = surfaceBg,
                                            unfocusedContainerColor = surfaceBg
                                        )
                                    )
                                }

                                items(filteredChannels, key = { "${it.id}_${it.streamUrl}" }) { ch ->
                                    val isCurrent = activeChannel?.streamUrl == ch.streamUrl
                                    Surface(
                                        onClick = {
                                            activeChannel = ch
                                            isPlayerPaused = false
                                            playerErrorText = null
                                            if (isAdmin && roomId.isNotBlank()) {
                                                CloudflareClient.updateM3uRoomStream(
                                                    context = context,
                                                    roomId = roomId,
                                                    streamUrl = ch.streamUrl,
                                                    channelTitle = ch.name
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isCurrent) primarySoft else surfaceBg,
                                        border = BorderStroke(1.dp, if (isCurrent) primaryBlue else borderColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background(subtleBg),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (ch.logoUrl.isNotBlank()) {
                                                    AsyncImage(
                                                        model = ch.logoUrl,
                                                        contentDescription = ch.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(Icons.Default.Tv, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(19.dp))
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = ch.name,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isCurrent) primaryBlue else textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = ch.groupTitle,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary,
                                                    maxLines = 1
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isCurrent) primaryBlue else subtleBg
                                            ) {
                                                Icon(
                                                    imageVector = if (isCurrent) Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                                                    contentDescription = "تشغيل",
                                                    tint = if (isCurrent) Color.White else primaryBlue,
                                                    modifier = Modifier
                                                        .padding(6.dp)
                                                        .size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Saved Playlists Tab (Admin Only)
                        if (isLoadingPlaylists) {
                            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = primaryBlue)
                            }
                        } else if (savedPlaylists.isEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "لا توجد قوائم M3U محفوظة بعد",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 13.sp,
                                    color = textSecondary
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(savedPlaylists, key = { it.id }) { pl ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = surfaceBg,
                                        border = BorderStroke(1.dp, borderColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(primarySoft),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(22.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = pl.name,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = pl.url.ifBlank { "قائمة نصية محفوظة" },
                                                    fontSize = 10.5.sp,
                                                    color = textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                onClick = {
                                                    playlistTitleInput = pl.name
                                                    m3uUrlInput = pl.url
                                                    m3uRawInput = pl.content
                                                    selectedTab = 0
                                                    loadUrlOrRawStream(pl.url, pl.content, syncToServer = true)
                                                },
                                                shape = RoundedCornerShape(9.dp),
                                                color = primaryBlue,
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 10.dp)
                                                ) {
                                                    Text("فتح", fontFamily = TajawalFontFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    CloudflareClient.deleteAdminM3uPlaylist(context, pl.id) { ok ->
                                                        if (ok) {
                                                            savedPlaylists.removeAll { it.id == pl.id }
                                                            Toast.makeText(context, "تم حذف القائمة", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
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

    if (showRoomChatDialog) {
        Dialog(onDismissRequest = { showRoomChatDialog = false }) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = surfaceBg,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier.fillMaxWidth().height(480.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("دردشة الغرفة", fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showRoomChatDialog = false }) { Text("إغلاق", fontFamily = TajawalFontFamily) }
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(roomChatMessages) { message ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (message.isMe) primarySoft else subtleBg)
                                    .padding(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(message.sender, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryBlue, modifier = Modifier.weight(1f))
                                    Text(message.time, fontSize = 9.sp, fontFamily = TajawalFontFamily, color = textSecondary)
                                }
                                Text(message.text, fontSize = 12.sp, fontFamily = TajawalFontFamily, color = textPrimary)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = roomChatDraft,
                            onValueChange = { roomChatDraft = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("اكتب رسالة...", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        )
                        Button(
                            enabled = roomChatDraft.isNotBlank() && !isStealthMode,
                            onClick = {
                                val messageText = roomChatDraft.trim()
                                if (messageText.isNotEmpty()) {
                                    roomSyncSocket.broadcastChatMessage(messageText)
                                    roomChatMessages.add(
                                        MoviesChatMessage(
                                            id = "m3u_${System.currentTimeMillis()}",
                                            sender = currentUserName,
                                            text = messageText,
                                            time = "الآن",
                                            isMe = true
                                        )
                                    )
                                    roomChatDraft = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("إرسال", fontFamily = TajawalFontFamily, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    if (showRoomMembersDialog && isAdmin && roomId.isNotBlank()) {
        RegisteredAccountsPickerDialog(
            initialSelectedIds = roomInvitedIds.toList(),
            onDismiss = { showRoomMembersDialog = false },
            onConfirm = { picked ->
                CloudflareClient.updateM3uRoomMembers(context, roomId, picked) { ok, updated ->
                    showRoomMembersDialog = false
                    if (ok) {
                        roomInvitedIds.clear()
                        roomInvitedIds.addAll(updated?.invitedUserIds ?: picked)
                        RoomNavState.activeM3uInvitedIds = roomInvitedIds.toList()
                        Toast.makeText(context, "تمت إضافة الحسابات للغرفة بنجاح", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "تعذر تحديث أعضاء الغرفة", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showDeleteRoomConfirmDialog && isAdmin && roomId.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingRoom) showDeleteRoomConfirmDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            title = {
                AppSettingsManager.EnforceSecureDialogWindow()
                Text("حذف وإنهاء الغرفة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
            },
            text = {
                Text(
                    text = "هل تريد حذف غرفة \"${roomTitle.ifBlank { "M3U" }}\" نهائياً؟ لن يتمكن المشاهدون من الوصول إليها بعد الحذف.",
                    fontFamily = TajawalFontFamily,
                    fontSize = 13.sp,
                    color = textPrimary
                )
            },
            confirmButton = {
                Button(
                    enabled = !isDeletingRoom,
                    onClick = {
                        isDeletingRoom = true
                        CloudflareClient.deleteM3uRoom(context, roomId) { ok ->
                            isDeletingRoom = false
                            showDeleteRoomConfirmDialog = false
                            if (ok) {
                                Toast.makeText(context, "تم حذف وإنهاء الغرفة نهائياً", Toast.LENGTH_SHORT).show()
                                onBack()
                            } else {
                                Toast.makeText(context, "تعذر حذف الغرفة، حاول مجدداً", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(if (isDeletingRoom) "جاري الحذف..." else "حذف نهائي", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeletingRoom,
                    onClick = { showDeleteRoomConfirmDialog = false }
                ) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = textSecondary)
                }
            },
            containerColor = surfaceBg,
            shape = RoundedCornerShape(18.dp)
        )
    }
}
