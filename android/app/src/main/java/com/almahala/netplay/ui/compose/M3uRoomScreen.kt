package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.UserProfile
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.GlobalV2RayManager
import com.almahala.netplay.network.LocalVlessHttpProxy
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.VlessWsProxyEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import javax.net.SocketFactory
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class ParsedM3uChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String = "",
    val groupTitle: String = "عام"
)

private enum class M3uRoomSubTab {
    PLAYER,
    CHAT,
    CAMERAS,
    INTERCOM,
    USERS,
    SETTINGS
}

private fun parseM3uContent(raw: String): List<ParsedM3uChannel> {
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
            } else ""
            pendingLogo = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            pendingGroup = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)?.trim()?.ifBlank { "عام" } ?: "عام"
        } else if (!line.startsWith("#")) {
            if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                index++
                val cleanName = pendingName.ifBlank { line.substringAfterLast('/').substringBefore('?').ifBlank { "قناة $index" } }
                result.add(ParsedM3uChannel("ch_$index", cleanName, line, pendingLogo, pendingGroup))
            }
            pendingName = ""
            pendingLogo = ""
            pendingGroup = "عام"
        }
    }
    return result
}

private fun looksLikeDirectVideoStream(url: String): Boolean {
    val clean = url.trim().lowercase().substringBefore('?').substringBefore('#')
    return clean.endsWith(".m3u8") ||
        clean.endsWith(".mp4") ||
        clean.endsWith(".mkv") ||
        clean.endsWith(".webm") ||
        clean.endsWith(".ts") ||
        clean.endsWith(".flv") ||
        clean.endsWith(".aac") ||
        clean.endsWith(".mp3") ||
        url.contains("output=hls", ignoreCase = true) ||
        url.contains("output=mpegts", ignoreCase = true) ||
        (url.contains("/live/", ignoreCase = true) && !url.contains("get.php", ignoreCase = true))
}

@Composable
fun RegisteredAccountsPickerDialog(
    initialSelectedIds: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val isDark = tokens.isDark
    val surfaceBg = tokens.dialogContainer
    val subtleBg = tokens.surfaceVariant
    val inputBg = tokens.pillBg
    val borderColor = tokens.border
    val primaryBlue = tokens.primary
    val primarySoft = tokens.primarySoft
    val textPrimary = tokens.textPrimary
    val textSecondary = tokens.textSecondary

    val currentUserId = remember { CloudflareClient.getCurrentUserId(context).trim().lowercase() }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val allUsers = remember { mutableStateListOf<UserProfile>() }
    val selectedIds = remember {
        mutableStateListOf<String>().apply { addAll(initialSelectedIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) }
    }

    fun loadUsers() {
        isLoading = true
        loadError = null
        CloudflareClient.getAllUsers(context) { ok, list ->
            isLoading = false
            if (ok && list != null) {
                allUsers.clear()
                allUsers.addAll(list.filter { u ->
                    val idLower = u.id.trim().lowercase()
                    idLower.isNotEmpty() && idLower != currentUserId
                })
            } else {
                loadError = "تعذر تحميل قائمة الحسابات المسجلة"
            }
        }
    }

    LaunchedEffect(Unit) { loadUsers() }

    val filteredUsers = remember(searchQuery, allUsers.toList()) {
        val q = searchQuery.trim()
        if (q.isEmpty()) allUsers.toList()
        else allUsers.filter { it.fullName.contains(q, true) || it.username.contains(q, true) || it.email.contains(q, true) || it.id.contains(q, true) }
    }

    fun isUserSelected(u: UserProfile): Boolean {
        val aliases = listOf(u.id, u.username, u.email).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return selectedIds.any { s -> aliases.contains(s.trim().lowercase()) }
    }

    fun toggleUser(u: UserProfile) {
        val aliases = listOf(u.id, u.username, u.email).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (isUserSelected(u)) selectedIds.removeAll { s -> aliases.contains(s.trim().lowercase()) }
        else {
            val canonicalId = u.id.ifBlank { u.username }.trim()
            if (canonicalId.isNotEmpty()) selectedIds.add(canonicalId)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(shape = RoundedCornerShape(22.dp), color = surfaceBg, border = BorderStroke(1.dp, borderColor), shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth(0.92f).heightIn(min = 340.dp, max = 580.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("إضافة حسابات للغرفة", fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text("اختر من الحسابات المسجلة لتظهر الغرفة لديهم", fontSize = 11.5.sp, fontFamily = TajawalFontFamily, color = textSecondary)
                        }
                        Surface(shape = RoundedCornerShape(10.dp), color = primarySoft) {
                            Text("${selectedIds.size} محدد", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryBlue, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("ابحث بالاسم أو اسم المستخدم...", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = primaryBlue, unfocusedBorderColor = borderColor, focusedContainerColor = inputBg, unfocusedContainerColor = inputBg)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        when {
                            isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = primaryBlue) }
                            loadError != null -> Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(loadError.orEmpty(), fontFamily = TajawalFontFamily, fontSize = 13.sp, color = textSecondary)
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(onClick = { loadUsers() }) { Text("إعادة المحاولة", fontFamily = TajawalFontFamily, fontSize = 12.sp) }
                            }
                            filteredUsers.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("لا توجد حسابات مطابقة", fontFamily = TajawalFontFamily, fontSize = 13.sp, color = textSecondary) }
                            else -> LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
                                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(primaryBlue.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                                                if (user.avatarUrl.isNotBlank()) AsyncImage(model = user.avatarUrl, contentDescription = displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                else Text(displayName.firstOrNull()?.uppercase() ?: "U", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = primaryBlue)
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(displayName, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("@${user.username.ifBlank { user.id }}", fontSize = 11.sp, color = textSecondary, maxLines = 1)
                                            }
                                            Checkbox(checked = selected, onCheckedChange = { toggleUser(user) }, colors = CheckboxDefaults.colors(checkedColor = primaryBlue))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, borderColor), modifier = Modifier.weight(0.8f).height(42.dp)) {
                            Text("إلغاء", fontFamily = TajawalFontFamily, fontSize = 13.sp, color = textSecondary)
                        }
                        Button(onClick = { onConfirm(selectedIds.toList()) }, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = primaryBlue), modifier = Modifier.weight(1.2f).height(42.dp)) {
                            Text("حفظ (${selectedIds.size})", fontFamily = TajawalFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

/**
 * M3U Lobby Screen — Supports private room creation, code join, and member management.
 */
@Composable
fun M3uLobbyScreen(
    onBack: () -> Unit,
    onEnterRoom: (CloudflareClient.M3uRoomItem) -> Unit,
    onOpenCreateRoom: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val isAdmin = remember { AppSettingsManager.isCurrentUserManagerOnly(context) }

    val isDark = isAppInDarkTheme()
    val lobbyTokens = appTokens()
    val screenBg = if (lobbyTokens.isBlueGlass) Color.Transparent else if (isDark) DarkBg else getAppScreenBackground()
    val surfaceBg = lobbyTokens.surface
    val subtleBg = lobbyTokens.surfaceVariant
    val borderColor = lobbyTokens.border
    val cardBorderColor = if (lobbyTokens.isBlueGlass) lobbyTokens.border else if (isDark) DarkBorder else Color(0xFFE2EAFD)
    val primaryBlue = lobbyTokens.primary
    val primarySoft = lobbyTokens.primarySoft
    val textPrimary = lobbyTokens.textPrimary
    val textSecondary = lobbyTokens.textSecondary

    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }
    var isJoinRoomDialogOpen by remember { mutableStateOf(false) }
    var joinRoomCodeInput by remember { mutableStateOf("") }
    var joinErrorMessage by remember { mutableStateOf<String?>(null) }
    var isVerifyingJoin by remember { mutableStateOf(false) }
    var roomToDeleteConfirm by remember { mutableStateOf<CloudflareClient.M3uRoomItem?>(null) }
    var isDeletingRoom by remember { mutableStateOf(false) }
    var editingRoomForMembers by remember { mutableStateOf<CloudflareClient.M3uRoomItem?>(null) }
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

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { refreshRooms() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshRooms()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filteredRooms = remember(rooms.toList(), searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) rooms.toList()
        else rooms.filter { it.title.contains(q, true) || it.roomCode.contains(q, true) || it.hostName.contains(q, true) }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                // 1. TOP HEADER (YouTubeLobbyScreen-matched circular buttons + centered title/subtitle)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(36.dp)
                            .background(surfaceBg, CircleShape)
                            .border(1.dp, borderColor, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowForward,
                            contentDescription = "رجوع",
                            tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "غرف المشاهدة الخاصة (M3U)",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = if (rooms.isEmpty()) "بث M3U / M3U8 / TS / MP4 المتزامن" else "${rooms.size} غرفة خاصة متاحة الآن",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = textSecondary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = { isSearchActive = !isSearchActive },
                            modifier = Modifier
                                .size(34.dp)
                                .background(surfaceBg, CircleShape)
                                .border(1.dp, borderColor, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (isSearchActive) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "بحث",
                                tint = primaryBlue,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                refreshRooms()
                                Toast.makeText(context, "تم تحديث الغرف النشطة", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(34.dp)
                                .background(surfaceBg, CircleShape)
                                .border(1.dp, borderColor, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "تحديث",
                                tint = primaryBlue,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Expandable Rounded Search Bar
                AnimatedVisibility(visible = isSearchActive) {
                    Column {
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    "ابحث برمز الغرفة أو العنوان أو المضيف...",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = RoundedCornerShape(23.dp),
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(16.dp))
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary,
                                focusedContainerColor = surfaceBg,
                                unfocusedContainerColor = lobbyTokens.pillBg,
                                focusedBorderColor = primaryBlue,
                                unfocusedBorderColor = borderColor,
                                cursorColor = primaryBlue
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                if (isAdmin) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = primarySoft,
                        border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                            Text(
                                text = "🛡️ حساب المدير (تظهر كافة غرف M3U الخاصة مع إدارة الأعضاء المصرحة والحذف)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E40AF)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 2. ORGANIZED MODERN ACTION CARD (YouTubeLobbyScreen-matched 20dp card + Join by Code modal button)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(primarySoft)
                                    .border(1.dp, primaryBlue.copy(alpha = 0.3f), RoundedCornerShape(11.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistPlay,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "المشاهدة الخاصة المدارة (M3U)",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "أنشئ غرفتك الخاصة أو انضم للغرف المصرحة بالكود",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BlueGlassPrimaryButton(
                                text = "إنشاء غرفة",
                                icon = Icons.Default.AddCircleOutline,
                                height = 44.dp,
                                cornerRadius = 15.dp,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1.1f),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onOpenCreateRoom()
                                }
                            )

                            BlueGlassSecondaryButton(
                                text = "دخول بكود",
                                icon = Icons.Default.VpnKey,
                                height = 44.dp,
                                cornerRadius = 15.dp,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(0.95f),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    joinRoomCodeInput = ""
                                    joinErrorMessage = null
                                    isJoinRoomDialogOpen = true
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Active Rooms Counter Chip Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(Color(0xFF10B981), CircleShape)
                        )
                        Text(
                            text = if (isAdmin) "كل غرف M3U (${filteredRooms.size})" else "الغرف المتاحة (${filteredRooms.size})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = primarySoft,
                        border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.25f))
                    ) {
                        Text(
                            text = "M3U / TS / MP4",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = primaryBlue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 3. ROOMS LIST / EMPTY STATE
                if (isLoadingRooms && filteredRooms.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = primaryBlue, modifier = Modifier.size(32.dp))
                    }
                } else if (filteredRooms.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = surfaceBg,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(primarySoft, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistPlay,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Text(
                                text = "لا توجد غرف متاحة لحسابك حالياً",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "عند إضافتك من الإدارة أو إدخال كود الغرفة الخاصة (#M3U-) ستتمكن من الدخول والمشاهدة المتزامنة فوراً.",
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(filteredRooms, key = { it.roomId }) { room ->
                            Surface(
                                onClick = { onEnterRoom(room) },
                                shape = RoundedCornerShape(18.dp),
                                color = surfaceBg,
                                border = BorderStroke(1.dp, cardBorderColor),
                                shadowElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 96.dp, height = 68.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(Color(0xFF0F172A)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlaylistPlay,
                                                contentDescription = room.title,
                                                tint = Color(0xFF60A5FA),
                                                modifier = Modifier.size(30.dp)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .background(Color(0xCC2563EB), RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = room.fileType.uppercase().ifBlank { "M3U" },
                                                    fontSize = 8.5.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = room.title.ifBlank { "غرفة مشاهدة خاصة" },
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "بث M3U متزامن • ${room.fileType.uppercase().ifBlank { "STREAM" }}",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(18.dp)
                                                        .background(primaryBlue, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = room.hostName.take(1).ifBlank { "إ" },
                                                        fontSize = 9.sp,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Text(
                                                    text = room.hostName.ifBlank { "الإدارة" },
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary
                                                )
                                                Text(
                                                    text = "• 🔒 خاصة",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFFB45309)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = borderColor.copy(alpha = 0.6f), thickness = 0.8.dp)
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.25f) else Color(0xFFFEF2F2),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF991B1B) else Color(0xFFFECACA))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .background(Color(0xFFDC2626), CircleShape)
                                                )
                                                Text(
                                                    text = "${room.invitedUserIds.size} مصرح له",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626)
                                                )
                                            }
                                        }

                                        Surface(
                                            onClick = {
                                                try {
                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    clipboard.setPrimaryClip(ClipData.newPlainText("كود الغرفة", room.roomCode))
                                                    Toast.makeText(context, "تم نسخ كود الغرفة (${room.roomCode})", Toast.LENGTH_SHORT).show()
                                                } catch (_: Exception) {}
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = subtleBg,
                                            border = BorderStroke(1.dp, borderColor)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = "نسخ",
                                                    tint = textSecondary,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Text(
                                                    text = room.roomCode,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = textPrimary
                                                )
                                            }
                                        }

                                        val canManageRoom = isAdmin || (room.hostId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (canManageRoom) {
                                                IconButton(
                                                    onClick = { editingRoomForMembers = room },
                                                    modifier = Modifier
                                                        .size(34.dp)
                                                        .background(primarySoft, CircleShape)
                                                        .border(1.dp, primaryBlue.copy(alpha = 0.35f), CircleShape)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.GroupAdd,
                                                        contentDescription = "الأعضاء المصرح لهم",
                                                        tint = primaryBlue,
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        roomToDeleteConfirm = room
                                                    },
                                                    modifier = Modifier
                                                        .size(34.dp)
                                                        .background(Color(0xFFFEF2F2), CircleShape)
                                                        .border(1.dp, Color(0xFFFECACA), CircleShape)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DeleteForever,
                                                        contentDescription = "حذف وإنهاء الغرفة",
                                                        tint = Color(0xFFDC2626),
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                            }

                                            IconButton(
                                                onClick = { onEnterRoom(room) },
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .background(primaryBlue, CircleShape)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ArrowBack,
                                                    contentDescription = "دخول الغرفة",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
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
        }

        // JOIN BY CODE MODAL DIALOG (YouTubeLobbyScreen-matched)
        if (isJoinRoomDialogOpen) {
            Dialog(
                onDismissRequest = { if (!isVerifyingJoin) isJoinRoomDialogOpen = false },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    securePolicy = AppSettingsManager.composeSecurePolicy()
                )
            ) {
                AppSettingsManager.EnforceSecureDialogWindow()
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = surfaceBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "الانضمام إلى غرفة M3U بكود 🔑",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            IconButton(
                                onClick = { isJoinRoomDialogOpen = false },
                                modifier = Modifier.size(30.dp),
                                enabled = !isVerifyingJoin
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }

                        OutlinedTextField(
                            value = joinRoomCodeInput,
                            onValueChange = {
                                joinRoomCodeInput = it
                                joinErrorMessage = null
                            },
                            label = { Text("كود الغرفة", fontSize = 12.sp, fontFamily = TajawalFontFamily) },
                            placeholder = { Text("مثال: #M3U-492104", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            singleLine = true,
                            isError = joinErrorMessage != null,
                            enabled = !isVerifyingJoin,
                            trailingIcon = {
                                IconButton(onClick = {
                                    try {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                                        if (clip.isNotEmpty()) {
                                            joinRoomCodeInput = clip
                                            joinErrorMessage = null
                                        }
                                    } catch (_: Exception) {}
                                }) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = primaryBlue, modifier = Modifier.size(18.dp))
                                }
                            }
                        )

                        joinErrorMessage?.let { errMsg ->
                            Text(
                                text = errMsg,
                                color = Color(0xFFDC2626),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily
                            )
                        }

                        Button(
                            onClick = {
                                val code = joinRoomCodeInput.trim()
                                if (code.isEmpty()) {
                                    joinErrorMessage = "يرجى إدخال كود الغرفة"
                                    return@Button
                                }
                                isVerifyingJoin = true
                                joinErrorMessage = null
                                CloudflareClient.verifyM3uRoomByCode(context, code) { ok, matched, err ->
                                    isVerifyingJoin = false
                                    if (ok && matched != null) {
                                        isJoinRoomDialogOpen = false
                                        onEnterRoom(matched)
                                    } else {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        joinErrorMessage = err ?: "رمز الغرفة غير صحيح أو الغرفة غير متاحة لحسابك"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                            enabled = !isVerifyingJoin
                        ) {
                            if (isVerifyingJoin) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
                            } else {
                                Text("انضمام الآن", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        // DELETE CONFIRM DIALOG (Admin)
        roomToDeleteConfirm?.let { targetRoom ->
            Dialog(
                onDismissRequest = { if (!isDeletingRoom) roomToDeleteConfirm = null },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    securePolicy = AppSettingsManager.composeSecurePolicy()
                )
            ) {
                AppSettingsManager.EnforceSecureDialogWindow()
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, Color(0xFFFECACA)),
                    modifier = Modifier
                        .fillMaxWidth(0.88f)
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .background(Color(0xFFFEF2F2), CircleShape)
                                .border(1.dp, Color(0xFFFECACA), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(25.dp))
                        }
                        Text(
                            text = "حذف وإنهاء الغرفة نهائياً",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "هل أنت متأكد من حذف وإنهاء غرفة \"${targetRoom.title}\"؟",
                            fontSize = 12.sp,
                            fontFamily = TajawalFontFamily,
                            color = textSecondary,
                            textAlign = TextAlign.Center
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { roomToDeleteConfirm = null },
                                enabled = !isDeletingRoom,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, borderColor),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text("إلغاء", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            }
                            Button(
                                onClick = {
                                    isDeletingRoom = true
                                    CloudflareClient.deleteM3uRoom(context, targetRoom.roomId) { ok ->
                                        isDeletingRoom = false
                                        roomToDeleteConfirm = null
                                        if (ok) {
                                            rooms.removeAll { it.roomId == targetRoom.roomId }
                                            Toast.makeText(context, "تم حذف الغرفة بنجاح", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "تعذر حذف الغرفة", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                enabled = !isDeletingRoom,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                if (isDeletingRoom) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                } else {
                                    Text("حذف وإنهاء", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingRoomForMembers?.let { targetRoom ->
        RegisteredAccountsPickerDialog(
            initialSelectedIds = targetRoom.invitedUserIds,
            onDismiss = { editingRoomForMembers = null },
            onConfirm = { picked ->
                CloudflareClient.updateM3uRoomMembers(context, targetRoom.roomId, picked) { ok, updated ->
                    editingRoomForMembers = null
                    if (ok && updated != null) {
                        val idx = rooms.indexOfFirst { it.roomId == updated.roomId }
                        if (idx >= 0) rooms[idx] = updated
                        Toast.makeText(context, "تم تحديث الأعضاء بنجاح", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    AppSettingsManager.EnforceRoomScreenshotProtection()

    val localView = LocalView.current
    DisposableEffect(Unit) {
        var prevSound = true
        try {
            prevSound = localView.isSoundEffectsEnabled
            localView.isSoundEffectsEnabled = false
        } catch (_: Throwable) {}
        onDispose {
            try { localView.isSoundEffectsEnabled = prevSound } catch (_: Throwable) {}
            runCatching { LocalVlessHttpProxy.stop(clearActiveNode = true) }
        }
    }

    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context).ifBlank { "مشاهد" } }
    val currentUserEmail = remember { UserManager.getCurrentUser(context)?.email.orEmpty() }
    val currentUserAvatar = remember(currentUserId, currentUserName) {
        UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, currentUserId, currentUserName)
    }
    val isAppOwner = remember { AppSettingsManager.isCurrentUserManagerOnly(context) }
    val isAdmin = isAppOwner
    val isStealthMode = remember { RoomNavState.isStealthMode }
    val zegoRoomId = remember(roomId) { roomId.trim().ifBlank { "m3u_default_room" } }

    val userAliases = remember(currentUserId, currentUserName, currentUserEmail) {
        listOf(currentUserId, currentUserName, currentUserEmail).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
    var serverHostId by remember(roomId) { mutableStateOf("") }
    val isHost = remember(roomId, isAppOwner, serverHostId, userAliases, isStealthMode) {
        !isStealthMode && (isAppOwner || (serverHostId.isNotBlank() && userAliases.contains(serverHostId.trim().lowercase())))
    }
    val hasInitialTrustedAccess = remember(roomId, isAppOwner, initialInvitedIds) {
        isAppOwner ||
            initialInvitedIds.any { id ->
                val clean = id.trim()
                clean.isNotEmpty() && clean != "*" && userAliases.contains(clean.lowercase())
            }
    }
    var accessVerified by remember(roomId) { mutableStateOf(hasInitialTrustedAccess) }

    var activeSubTab by remember(roomId) { mutableStateOf(M3uRoomSubTab.PLAYER) }
    var isPlayerExpanded by remember(roomId) { mutableStateOf(false) }
    var isFullscreenPlay by remember(roomId) { mutableStateOf(false) }
    var isFullscreenFillScreen by remember(roomId) { mutableStateOf(FullscreenHudPrefs.fillScreen(context)) }
    LaunchedEffect(isFullscreenPlay, isFullscreenFillScreen) {
        MediaStreamPlaybackHolder.setFullscreenFill(isFullscreenPlay && isFullscreenFillScreen)
    }
    DisposableEffect(Unit) {
        onDispose { MediaStreamPlaybackHolder.setFullscreenFill(false) }
    }
    var isWebViewMounted by remember(roomId) { mutableStateOf(false) }
    var isRoomDisposed by remember(roomId) { mutableStateOf(false) }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var unreadChatCount by remember(roomId) { mutableIntStateOf(0) }
    val webViewRefHolder = remember(roomId) { AtomicReference<WebView?>(null) }
    val textureViewRefHolder = remember(roomId) { AtomicReference<TextureView?>(null) }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }

    // M3U / Channels State
    val roomInvitedIds = remember(roomId) { mutableStateListOf<String>().apply { addAll(initialInvitedIds) } }
    val parsedChannels = remember(roomId) { mutableStateListOf<ParsedM3uChannel>() }
    var m3uRawInput by remember(roomId) { mutableStateOf(initialM3uContent) }
    var m3uUrlInput by remember(roomId) { mutableStateOf(initialStreamUrl) }
    var channelSearchQuery by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("الكل") }
    var showAdminPlaylistBox by remember { mutableStateOf(false) }
    var showRoomMembersDialog by remember { mutableStateOf(false) }
    var showSavedPlaylistsDialog by remember { mutableStateOf(false) }
    var showGoogleWebBrowser by remember(roomId) { mutableStateOf(false) }
    var showSubtitleStudio by remember(roomId) { mutableStateOf(false) }
    var isBrowserCaptureActive by remember(roomId) { mutableStateOf(true) }
    var browserLastUrl by remember(roomId) { mutableStateOf("https://www.google.com") }
    val browserCapturedStreams = remember(roomId) { mutableStateListOf<M3uCapturedStreamItem>() }
    val browserRejectedUrls = remember(roomId) { mutableStateListOf<String>() }
    val movieSites = remember { mutableStateListOf<CloudflareClient.MovieSiteItem>().apply { addAll(CloudflareClient.getCachedMovieSites(context)) } }
    var showMovieSitesMenuNormal by remember { mutableStateOf(false) }
    var showMovieSitesMenuFullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(roomId) {
        CloudflareClient.fetchMovieSites(context) { ok, list ->
            if (list.isNotEmpty() || (ok && movieSites.isEmpty())) {
                movieSites.clear()
                movieSites.addAll(list)
            }
        }
    }
    var settingsShowShortCaptured by remember(roomId) { mutableStateOf(false) }
    var showChannelsCapturedSection by remember(roomId) { mutableStateOf(true) }
    val savedPlaylists = remember { mutableStateListOf<CloudflareClient.AdminM3uPlaylistItem>() }

    // Playback State (Retained)
    LaunchedEffect(roomId, isHost) {
        MediaStreamPlaybackHolder.ensureRoomSession(context, zegoRoomId, roomTitle, MediaStreamRoomKind.M3U, isHost)
    }

    val currentStreamUrl = MediaStreamPlaybackHolder.currentStreamUrl
    val isPlaying = MediaStreamPlaybackHolder.isPlaying
    val videoVolume = MediaStreamPlaybackHolder.userVolume
    val currentPositionSec = MediaStreamPlaybackHolder.currentPositionSec
    val totalDurationSec = MediaStreamPlaybackHolder.totalDurationSec
    val shareVideoAudioEnabled = MediaStreamPlaybackHolder.shareVideoAudioEnabled
    var isScrubbingVideoSlider by remember { mutableStateOf(false) }
    var sliderScrubSec by remember { mutableFloatStateOf(0f) }
    val displayPositionSec = if (isScrubbingVideoSlider) sliderScrubSec else currentPositionSec
    var lastServerStreamUrl by remember(roomId) { mutableStateOf(initialStreamUrl.trim()) }
    var lastLocalChannelSwitchAt by remember(roomId) { mutableLongStateOf(0L) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }

    fun exitRoomCleanly() {
        if (isRoomDisposed) return
        isRoomDisposed = true
        remoteProtectedRoomUsers.clear()
        AppSettingsManager.setRemoteRoomProtection(context, false)
        try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
        try { roomMediaRecorder?.release() } catch (_: Throwable) {}
        roomMediaRecorder = null
        MediaStreamPlaybackHolder.releaseRoom(context.applicationContext, zegoRoomId)
        M3uSubtitleManager.clearForRoomExit()
        if (RoomNavState.activeRoomId == zegoRoomId || RoomNavState.activeRoomId == roomId) {
            RoomNavState.clear()
        }
        onBack()
    }

    fun applyParsedPlaylistOrDirect(streamUrl: String, m3uContent: String, fallbackTitle: String) {
        val activeUrl = MediaStreamPlaybackHolder.currentStreamUrl.trim()
        if (m3uContent.isNotBlank()) {
            m3uRawInput = m3uContent
            val chs = parseM3uContent(m3uContent)
            if (chs.isNotEmpty()) {
                parsedChannels.clear()
                parsedChannels.addAll(chs)
                val target = chs.find { it.streamUrl == streamUrl }
                    ?: chs.find { it.streamUrl == activeUrl }
                    ?: chs.first()
                if (MediaStreamPlaybackHolder.currentStreamUrl != target.streamUrl) {
                    MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, target.streamUrl, target.name, target.logoUrl, autoPlay = true)
                }
                return
            }
        }
        val cleanUrl = streamUrl.trim()
        if (cleanUrl.isNotBlank()) {
            if (looksLikeDirectVideoStream(cleanUrl)) {
                val single = ParsedM3uChannel("live_${cleanUrl.hashCode()}", fallbackTitle.ifBlank { "بث مباشر" }, cleanUrl, groupTitle = "بث مباشر")
                if (parsedChannels.none { it.streamUrl == cleanUrl }) parsedChannels.add(0, single)
                if (MediaStreamPlaybackHolder.currentStreamUrl != cleanUrl) {
                    MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, cleanUrl, single.name, autoPlay = true)
                }
            } else {
                CloudflareClient.fetchAdminM3uRemoteContent(context, cleanUrl) { ok, content ->
                    if (ok && content.startsWith("__DIRECT_STREAM__:")) {
                        val resolved = content.removePrefix("__DIRECT_STREAM__:").trim().ifBlank { cleanUrl }
                        val single = ParsedM3uChannel("live_${resolved.hashCode()}", fallbackTitle.ifBlank { "بث مباشر" }, resolved)
                        if (parsedChannels.none { it.streamUrl == resolved }) parsedChannels.add(0, single)
                        if (MediaStreamPlaybackHolder.currentStreamUrl != resolved) {
                            MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, resolved, single.name, autoPlay = true)
                        }
                    } else if (ok && content.isNotBlank()) {
                        val chs = parseM3uContent(content)
                        if (chs.isNotEmpty()) {
                            m3uRawInput = content
                            parsedChannels.clear()
                            parsedChannels.addAll(chs)
                            val target = chs.find { it.streamUrl == MediaStreamPlaybackHolder.currentStreamUrl } ?: chs.first()
                            if (MediaStreamPlaybackHolder.currentStreamUrl != target.streamUrl) {
                                MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, target.streamUrl, target.name, target.logoUrl, autoPlay = true)
                            }
                        } else if (MediaStreamPlaybackHolder.currentStreamUrl != cleanUrl) {
                            MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, cleanUrl, fallbackTitle, autoPlay = true)
                        }
                    } else if (MediaStreamPlaybackHolder.currentStreamUrl != cleanUrl) {
                        MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, cleanUrl, fallbackTitle, autoPlay = true)
                    }
                }
            }
        }
    }

    // Verify access & load latest room payload reliably (strict private access & instant expiry on delete)
    LaunchedEffect(roomId) {
        delay(150)
        if (!isRoomDisposed) isWebViewMounted = true
        if (hasInitialTrustedAccess && (initialM3uContent.isNotBlank() || initialStreamUrl.isNotBlank())) {
            applyParsedPlaylistOrDirect(initialStreamUrl, initialM3uContent, roomTitle)
        }
        CloudflareClient.fetchM3uRoomLatestWithStatus(context, zegoRoomId) { latest, httpCode ->
            if (isRoomDisposed) return@fetchM3uRoomLatestWithStatus
            if (httpCode == 403) {
                Toast.makeText(context, "انتهت صلاحية الدخول إلى هذه الغرفة الخاصة", Toast.LENGTH_SHORT).show()
                exitRoomCleanly()
                return@fetchM3uRoomLatestWithStatus
            }
            if (httpCode == 503) {
                if (hasInitialTrustedAccess || isAppOwner) {
                    accessVerified = true
                    Toast.makeText(context, "الخادم في وضع الحماية المؤقت، تم إبقاء الغرفة مفتوحة", Toast.LENGTH_SHORT).show()
                    return@fetchM3uRoomLatestWithStatus
                }
            }
            if (httpCode == 404 && !hasInitialTrustedAccess && !isAppOwner) {
                Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                exitRoomCleanly()
                return@fetchM3uRoomLatestWithStatus
            }
            if (latest != null) {
                val isServerHost = latest.hostId.isNotBlank() && userAliases.contains(latest.hostId.trim().lowercase())
                val hasExplicitInvite = latest.invitedUserIds.any { id ->
                    val clean = id.trim()
                    clean.isNotEmpty() && clean != "*" && userAliases.contains(clean.lowercase())
                }
                if (!isAppOwner && !isServerHost && !hasExplicitInvite) {
                    Toast.makeText(context, "ليس لديك صلاحية دخول هذه الغرفة الخاصة", Toast.LENGTH_SHORT).show()
                    exitRoomCleanly()
                    return@fetchM3uRoomLatestWithStatus
                }
                accessVerified = true
                if (latest.hostId.isNotBlank()) serverHostId = latest.hostId
                roomInvitedIds.clear()
                roomInvitedIds.addAll(latest.invitedUserIds)
                if (latest.streamUrl.isNotBlank()) lastServerStreamUrl = latest.streamUrl.trim()
                if (latest.m3uContent.isNotBlank() || latest.streamUrl.isNotBlank()) {
                    val targetUrl = latest.streamUrl.ifBlank { initialStreamUrl }
                    val targetContent = latest.m3uContent.ifBlank { initialM3uContent }
                    if (targetContent != m3uRawInput || targetUrl != MediaStreamPlaybackHolder.currentStreamUrl) {
                        applyParsedPlaylistOrDirect(targetUrl, targetContent, latest.currentChannelTitle.ifBlank { latest.title })
                    }
                }
            } else {
                CloudflareClient.fetchAccessibleM3uRooms(context) { list ->
                    if (isRoomDisposed) return@fetchAccessibleM3uRooms
                    val matched = list.find { it.roomId == zegoRoomId }
                    if (matched != null) {
                        accessVerified = true
                        if (matched.hostId.isNotBlank()) serverHostId = matched.hostId
                        roomInvitedIds.clear()
                        roomInvitedIds.addAll(matched.invitedUserIds)
                        if (matched.streamUrl.isNotBlank()) lastServerStreamUrl = matched.streamUrl.trim()
                        applyParsedPlaylistOrDirect(matched.streamUrl.ifBlank { initialStreamUrl }, matched.m3uContent.ifBlank { initialM3uContent }, matched.currentChannelTitle.ifBlank { matched.title })
                    } else if (hasInitialTrustedAccess || isAppOwner) {
                        accessVerified = true
                    } else {
                        Toast.makeText(context, "هذه الغرفة متاحة للحسابات المصرح لها أو المدير فقط", Toast.LENGTH_SHORT).show()
                        exitRoomCleanly()
                    }
                }
            }
        }
    }

    // Live polling sync for M3U rooms (catches Admin-pushed updates + kicks if room ended/deleted or access revoked)
    LaunchedEffect(accessVerified, zegoRoomId) {
        if (!accessVerified || zegoRoomId.isBlank()) return@LaunchedEffect
        var consecutiveNotFound = 0
        while (!isRoomDisposed) {
            delay(6000)
            CloudflareClient.fetchM3uRoomLatestWithStatus(context, zegoRoomId) { updated, httpCode ->
                if (isRoomDisposed) return@fetchM3uRoomLatestWithStatus
                if (httpCode == 403) {
                    Toast.makeText(context, "انتهت صلاحية الدخول إلى هذه الغرفة الخاصة", Toast.LENGTH_SHORT).show()
                    exitRoomCleanly()
                    return@fetchM3uRoomLatestWithStatus
                }
                if (httpCode == 503) {
                    consecutiveNotFound = 0
                    return@fetchM3uRoomLatestWithStatus
                }
                if (httpCode == 404) {
                    consecutiveNotFound++
                    if (consecutiveNotFound >= 2 && !isAppOwner) {
                        Toast.makeText(context, "تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                        exitRoomCleanly()
                    }
                    return@fetchM3uRoomLatestWithStatus
                }
                consecutiveNotFound = 0
                if (updated != null) {
                    val isServerHost = updated.hostId.isNotBlank() && userAliases.contains(updated.hostId.trim().lowercase())
                    val hasExplicitInvite = updated.invitedUserIds.any { id ->
                        val clean = id.trim()
                        clean.isNotEmpty() && clean != "*" && userAliases.contains(clean.lowercase())
                    }
                    if (!isAppOwner && !isServerHost && !hasExplicitInvite) {
                        Toast.makeText(context, "تم إلغاء صلاحية دخولك إلى هذه الغرفة", Toast.LENGTH_SHORT).show()
                        exitRoomCleanly()
                        return@fetchM3uRoomLatestWithStatus
                    }
                    roomInvitedIds.clear()
                    roomInvitedIds.addAll(updated.invitedUserIds)
                    val newStream = updated.streamUrl.trim()
                    if (updated.m3uContent.isNotBlank() && updated.m3uContent != m3uRawInput) {
                        m3uRawInput = updated.m3uContent
                        val chs = parseM3uContent(updated.m3uContent)
                        if (chs.isNotEmpty()) {
                            parsedChannels.clear()
                            parsedChannels.addAll(chs)
                        }
                    }
                    val recentlySwitchedLocally = System.currentTimeMillis() - lastLocalChannelSwitchAt <= 10_000L
                    if (newStream.isNotBlank() && newStream != lastServerStreamUrl) {
                        lastServerStreamUrl = newStream
                        if (!recentlySwitchedLocally && newStream != MediaStreamPlaybackHolder.currentStreamUrl) {
                            val title = updated.currentChannelTitle.ifBlank { parsedChannels.find { it.streamUrl == newStream }?.name ?: updated.title }
                            val meta = VlessWsProxyEngine.getStreamHeaders(newStream)
                            val lowerUrl = newStream.lowercase()
                            val needsVless = meta?.vlessNodeId?.isNotBlank() == true ||
                                lowerUrl.contains("vodu.me") ||
                                GlobalV2RayManager.isGlobalActive()
                            val curActive = VlessWsProxyEngine.getActiveVlessNode()
                            val derivedOrigin = meta?.origin?.ifBlank { VlessWsProxyEngine.resolveOriginFromUrl(newStream) }
                                ?: VlessWsProxyEngine.resolveOriginFromUrl(newStream)
                            val derivedRef = meta?.referer?.ifBlank { if (derivedOrigin.isNotBlank()) "$derivedOrigin/" else "" }
                                ?: if (derivedOrigin.isNotBlank()) "$derivedOrigin/" else ""
                            if (needsVless && (curActive == null || !VlessWsProxyEngine.isVlessWsTlsSupported(curActive))) {
                                CloudflareClient.fetchVlessNodes(context) { ok, list, activeId, _ ->
                                    val picked = if (ok) {
                                        val wanted = meta?.vlessNodeId.orEmpty()
                                        list.firstOrNull { wanted.isNotBlank() && it.id == wanted && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                            ?: list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                            ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                            ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                    } else null
                                    if (picked != null) {
                                        VlessWsProxyEngine.setActiveVlessNode(picked)
                                        GlobalV2RayManager.cacheNode(context, picked)
                                    }
                                    MediaStreamPlaybackHolder.selectAndLoadStream(
                                        context = context,
                                        roomId = zegoRoomId,
                                        streamUrl = newStream,
                                        title = title,
                                        autoPlay = true,
                                        forceReload = picked != null,
                                        referer = derivedRef,
                                        origin = derivedOrigin,
                                        userAgent = meta?.userAgent.orEmpty(),
                                        requiredVlessNodeId = picked?.id ?: meta?.vlessNodeId.orEmpty()
                                    )
                                }
                            } else {
                                MediaStreamPlaybackHolder.selectAndLoadStream(
                                    context = context,
                                    roomId = zegoRoomId,
                                    streamUrl = newStream,
                                    title = title,
                                    autoPlay = true,
                                    referer = derivedRef,
                                    origin = derivedOrigin,
                                    userAgent = meta?.userAgent.orEmpty(),
                                    requiredVlessNodeId = meta?.vlessNodeId.orEmpty()
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Voice / Camera / Chat states
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }
    var hasJoinedZegoAudio by remember(roomId) { mutableStateOf(false) }
    var hasRequestedBtConnectThisSession by remember { mutableStateOf(false) }

    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf(CameraBoxShape.ROUNDED) }
    var cameraLayoutMode by remember { mutableStateOf(YouTubeCameraLayoutMode.ALL_SMALL) }
    var isCameraSettingsOpen by remember { mutableStateOf(false) }
    var individuallyExpandedUserId by remember(roomId) { mutableStateOf<String?>(null) }
    val locallyMutedAudioIds = remember { mutableStateMapOf<String, Boolean>() }

    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }
    var isSendingImage by remember { mutableStateOf(false) }

    var selectedUserId by remember { mutableStateOf<String?>(null) }
    var isInviteFriendsDialogOpen by remember { mutableStateOf(false) }
    var friendsForInvite by remember { mutableStateOf(CloudflareClient.getLocalFriends(context).filter { !it.isBlocked }) }
    var isLoadingInviteFriends by remember { mutableStateOf(false) }
    val invitedFriendIds = remember(roomId) { mutableStateListOf<String>() }

    var grantedVideoControl by remember(roomId) { mutableStateOf(false) }
    var grantedModerator by remember(roomId) { mutableStateOf(false) }
    val roomUsers = remember(roomId) {
        mutableStateListOf<YouTubeRoomUser>().apply {
            if (!isStealthMode) {
                add(YouTubeRoomUser(currentUserId, currentUserName, if (isHost) "مضيف الغرفة 👑" else if (isAppOwner) "مالك التطبيق 🛡️" else "مشاهد", isHost = isHost, avatarBg = Color(0xFF2563EB), canChangeVideo = isHost || isAppOwner, avatarUrl = currentUserAvatar))
            }
        }
    }
    val myMemberRecord = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }
    val hasPlaybackPermission = !isStealthMode && (isHost || isAppOwner || grantedVideoControl || grantedModerator || (myMemberRecord?.canChangeVideo == true))

    val chatMessages = remember(roomId) {
        mutableStateListOf(YouTubeChatMessage("sys_${roomId}", "النظام", "مرحباً بك في ${roomTitle.ifBlank { "غرفة M3U" }}! البث والدردشة متزامنان ⚡", "الآن", false, Color(0xFF2563EB)))
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    LaunchedEffect(activeSubTab) { if (activeSubTab == M3uRoomSubTab.CHAT) unreadChatCount = 0 }
    LaunchedEffect(chatMessages.size, activeSubTab) {
        if (activeSubTab == M3uRoomSubTab.CHAT && chatMessages.isNotEmpty()) {
            try { chatListState.animateScrollToItem(chatMessages.size - 1) } catch (_: Throwable) {}
        }
    }
    LaunchedEffect(isCameraActive, isFrontCamera, isIntercomTalking, micSensitivity) {
        val level = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
        val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
        if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isSpeaking = isIntercomTalking, voiceLevel = level)
    }
    LaunchedEffect(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled) {
        ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
    }

    fun upsertRemoteUser(uId: String, uName: String, role: String = "مشاهد", hasCam: Boolean? = null, isFront: Boolean? = null, isTalking: Boolean? = null, voiceLevel: Float? = null, avatarUrl: String = "", canChangeVideo: Boolean? = null) {
        if (uId.isBlank() || uId.equals(currentUserId, true) || uId == "server" || uId.startsWith("stealth_")) return
        val safeName = uName.ifBlank { "مشاهد" }
        if (avatarUrl.isNotBlank()) CloudflareClient.cacheUserAvatar(context, uId, safeName, avatarUrl)
        val friendAvatar = friendsForInvite.find { it.id.equals(uId, true) || (safeName != "مشاهد" && (it.name.equals(safeName, true) || it.username.equals(safeName, true))) }?.avatarUrl.orEmpty()
        val resolvedAvatar = avatarUrl.ifBlank { friendAvatar }.ifBlank { CloudflareClient.getCachedUserAvatar(context, uId, safeName) }
        val idx = roomUsers.indexOfFirst { it.id.equals(uId, true) }
        val palette = listOf(Color(0xFF2563EB), Color(0xFF7C3AED), Color(0xFF059669), Color(0xFFD97706), Color(0xFFDB2777))
        val avatarColor = palette[kotlin.math.abs(uId.lowercase().hashCode()) % palette.size]
        if (idx >= 0) {
            val prev = roomUsers[idx]
            roomUsers[idx] = prev.copy(
                name = if (safeName != "مشاهد") safeName else prev.name,
                role = if (role != "مشاهد") role else prev.role,
                isOnline = true,
                hasCameraActive = hasCam ?: prev.hasCameraActive,
                isFrontCamera = isFront ?: prev.isFrontCamera,
                isSpeaking = isTalking ?: prev.isSpeaking,
                canChangeVideo = canChangeVideo ?: (prev.canChangeVideo || role.contains("مضيف") || role.contains("مشرف")),
                voiceLevel = voiceLevel ?: prev.voiceLevel,
                avatarUrl = resolvedAvatar.ifBlank { prev.avatarUrl }
            )
        } else {
            roomUsers.add(YouTubeRoomUser(uId, safeName, role, role.contains("مضيف"), true, isTalking ?: false, hasCam ?: false, isFront ?: true, avatarColor, canChangeVideo ?: (role.contains("مضيف") || role.contains("مشرف")), voiceLevel = voiceLevel ?: 0.8f, avatarUrl = resolvedAvatar))
        }
    }

    val syncSocket = remember(zegoRoomId) {
        MoviesSyncWebSocket(
            context = context,
            roomId = zegoRoomId,
            isStealthMode = isStealthMode,
            onMovieStreamMetaReceived = { streamUrl, referer, origin, userAgent, vlessNodeId ->
                val cleanUrl = streamUrl.trim()
                if (cleanUrl.isNotBlank()) {
                    VlessWsProxyEngine.setStreamHeaders(
                        cleanUrl,
                        VlessWsProxyEngine.StreamRequestHeaders(
                            referer = referer,
                            origin = origin,
                            userAgent = userAgent,
                            vlessNodeId = vlessNodeId
                        )
                    )
                }
            },
            onMovieChangeReceived = { streamUrl, title, posterUrl ->
                val cleanUrl = streamUrl.trim()
                if (cleanUrl.isNotBlank()) {
                    lastLocalChannelSwitchAt = System.currentTimeMillis()
                    lastServerStreamUrl = cleanUrl
                    val meta = VlessWsProxyEngine.getStreamHeaders(cleanUrl)
                    val wantedVlessId = meta?.vlessNodeId.orEmpty()
                    val currentActiveVless = VlessWsProxyEngine.getActiveVlessNode()
                    val safeTitle = title.ifBlank { "بث M3U متزامن" }
                    val lowerClean = cleanUrl.lowercase()
                    val isLikelyProtected = wantedVlessId.isNotBlank() ||
                        lowerClean.contains("vodu.me") ||
                        meta?.referer?.lowercase()?.contains("vodu.me") == true ||
                        GlobalV2RayManager.isGlobalActive()
                    val derivedOrigin = meta?.origin?.ifBlank { VlessWsProxyEngine.resolveOriginFromUrl(cleanUrl) }
                        ?: VlessWsProxyEngine.resolveOriginFromUrl(cleanUrl)
                    val derivedRef = meta?.referer?.ifBlank { if (derivedOrigin.isNotBlank()) "$derivedOrigin/" else "" }
                        ?: if (derivedOrigin.isNotBlank()) "$derivedOrigin/" else ""
                    val needsAutoVless = isLikelyProtected &&
                        (currentActiveVless == null ||
                            !VlessWsProxyEngine.isVlessWsTlsSupported(currentActiveVless) ||
                            (wantedVlessId.isNotBlank() && currentActiveVless.id != wantedVlessId))
                    if (needsAutoVless) {
                        // Fetch VLESS credentials securely using the Guest's own Bearer token (no Moderator needed, zero secrets over WebSocket)
                        val cachedNode = GlobalV2RayManager.getCachedActiveNode()
                        if (cachedNode != null &&
                            VlessWsProxyEngine.isVlessWsTlsSupported(cachedNode) &&
                            (wantedVlessId.isBlank() || cachedNode.id == wantedVlessId)
                        ) {
                            VlessWsProxyEngine.setActiveVlessNode(cachedNode)
                            MediaStreamPlaybackHolder.selectAndLoadStream(
                                context = context,
                                roomId = zegoRoomId,
                                streamUrl = cleanUrl,
                                title = safeTitle,
                                posterUrl = posterUrl,
                                autoPlay = true,
                                forceReload = true,
                                referer = derivedRef,
                                origin = derivedOrigin,
                                userAgent = meta?.userAgent.orEmpty(),
                                requiredVlessNodeId = cachedNode.id
                            )
                        } else {
                            CloudflareClient.fetchVlessNodes(context) { ok, list, activeId, _ ->
                                val picked = if (ok) {
                                    list.firstOrNull { wantedVlessId.isNotBlank() && it.id == wantedVlessId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                        ?: list.firstOrNull { activeId.isNotBlank() && it.id == activeId && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                        ?: list.firstOrNull { it.isActive && VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                        ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                                } else null
                                if (picked != null) {
                                    VlessWsProxyEngine.setActiveVlessNode(picked)
                                    GlobalV2RayManager.cacheNode(context, picked)
                                    Toast.makeText(context, "تم ربط توراي تلقائياً لتشغيل البث", Toast.LENGTH_SHORT).show()
                                }
                                MediaStreamPlaybackHolder.selectAndLoadStream(
                                    context = context,
                                    roomId = zegoRoomId,
                                    streamUrl = cleanUrl,
                                    title = safeTitle,
                                    posterUrl = posterUrl,
                                    autoPlay = true,
                                    forceReload = picked != null,
                                    referer = derivedRef,
                                    origin = derivedOrigin,
                                    userAgent = meta?.userAgent.orEmpty(),
                                    requiredVlessNodeId = picked?.id ?: wantedVlessId
                                )
                            }
                        }
                    } else {
                        MediaStreamPlaybackHolder.selectAndLoadStream(
                            context = context,
                            roomId = zegoRoomId,
                            streamUrl = cleanUrl,
                            title = safeTitle,
                            posterUrl = posterUrl,
                            autoPlay = true,
                            referer = derivedRef,
                            origin = derivedOrigin,
                            userAgent = meta?.userAgent.orEmpty(),
                            requiredVlessNodeId = wantedVlessId.ifBlank { currentActiveVless?.id.orEmpty() }
                        )
                    }
                }
            },
            onPlaybackStateReceived = { playState, pos ->
                if (!MediaStreamPlaybackHolder.isLiveStream && pos >= 0f && kotlin.math.abs(MediaStreamPlaybackHolder.currentPositionSec - pos) > 1.8f) MediaStreamPlaybackHolder.seekTo(pos)
                if (playState != MediaStreamPlaybackHolder.isPlaying) MediaStreamPlaybackHolder.setPlaybackPlaying(context, playState)
            },
            onChatMessageReceived = { incoming ->
                chatMessages.add(
                    YouTubeChatMessage(
                        id = if (chatMessages.any { it.id == incoming.id }) "${incoming.id}_${UUID.randomUUID().toString().take(6)}" else incoming.id,
                        sender = incoming.sender,
                        text = when {
                            incoming.text.startsWith("[IMAGE]:") -> "📷 صورة"
                            incoming.text.startsWith("[AUDIO]:") -> "🎤 رسالة صوتية"
                            else -> incoming.text
                        },
                        time = incoming.time,
                        isMe = false,
                        avatarColor = incoming.avatarColor,
                        imageUrl = if (incoming.text.startsWith("[IMAGE]:")) incoming.text.removePrefix("[IMAGE]:") else incoming.imageUrl,
                        audioUrl = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(0) else incoming.audioUrl,
                        audioDurationSec = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(1)?.toIntOrNull() ?: 0 else incoming.audioDurationSec
                    )
                )
                if (activeSubTab != M3uRoomSubTab.CHAT) unreadChatCount++
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
                    val level = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, voiceLevel = level, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                        client.broadcastVideoAudioShareState(MediaStreamPlaybackHolder.shareVideoAudioEnabled)
                        val curUrl = MediaStreamPlaybackHolder.currentStreamUrl
                        if (curUrl.isNotBlank()) {
                            val meta = VlessWsProxyEngine.getStreamHeaders(curUrl)
                            val activeVlessId = VlessWsProxyEngine.getActiveVlessNode()?.id.orEmpty()
                                .ifBlank { meta?.vlessNodeId.orEmpty() }
                            client.broadcastMovieChange(
                                streamUrl = curUrl,
                                title = MediaStreamPlaybackHolder.currentMediaTitle,
                                posterUrl = MediaStreamPlaybackHolder.currentPosterUrl,
                                positionSec = MediaStreamPlaybackHolder.currentPositionSec,
                                isPlaying = MediaStreamPlaybackHolder.isPlaying,
                                referer = meta?.referer.orEmpty(),
                                origin = meta?.origin.orEmpty(),
                                userAgent = meta?.userAgent.orEmpty(),
                                vlessNodeId = activeVlessId
                            )
                        }
                    }
                }
            },
            onMemberActionReceived = { targetId, action ->
                val matchesMe = targetId.equals(currentUserId, ignoreCase = true) ||
                    userAliases.any { it.equals(targetId.trim(), ignoreCase = true) }
                if (matchesMe) {
                    val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                    when (action) {
                        "KICK" -> { Toast.makeText(context, "تم إخراجك من الغرفة", Toast.LENGTH_LONG).show(); exitRoomCleanly() }
                        "MUTE_VOICE" -> {
                            isIntercomTalking = false; ZegoCallManager.stopPublishingAudio(); ZegoCallManager.setMicrophoneMute(true); RealVoipEngine.setMute(true)
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                        }
                        "UNMUTE_VOICE" -> { if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false) }
                        "MUTE_CHAT" -> { if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true) }
                        "UNMUTE_CHAT" -> { if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false) }
                        "ALLOW_VIDEO" -> {
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            Toast.makeText(context, "تم منحك صلاحية تغيير القنوات والتحكم بالبث 🎬", Toast.LENGTH_SHORT).show()
                        }
                        "RESTRICT_VIDEO" -> {
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            Toast.makeText(context, "تم إيقاف صلاحية التحكم بالبث 🔒", Toast.LENGTH_SHORT).show()
                        }
                        "SET_MODERATOR" -> {
                            grantedModerator = true
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            Toast.makeText(context, "تمت ترقيتك لمشرف داخل هذه الغرفة 🛡️", Toast.LENGTH_SHORT).show()
                        }
                        "DEMOTE" -> {
                            grantedModerator = false
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
                            Toast.makeText(context, "تم إلغاء صلاحية الإشراف والتحكم", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    val idx = roomUsers.indexOfFirst { it.id.equals(targetId, ignoreCase = true) }
                    if (idx >= 0) {
                        when (action) {
                            "KICK" -> roomUsers.removeAll { it.id.equals(targetId, ignoreCase = true) }
                            "MUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                            "UNMUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                            "MUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                            "UNMUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                            "ALLOW_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            "RESTRICT_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            "SET_MODERATOR" -> roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            "DEMOTE" -> roomUsers[idx] = roomUsers[idx].copy(role = "مشاهد", canChangeVideo = false)
                        }
                    }
                }
            },
            onVoiceStateReceived = { uId, uName, talking -> upsertRemoteUser(uId, uName, isTalking = talking) },
            onVoiceLevelReceived = { uId, talking, level -> upsertRemoteUser(uId, "مشاهد", isTalking = talking, voiceLevel = level) },
            onCameraStateReceived = { uId, uName, camOn, front -> upsertRemoteUser(uId, uName, hasCam = camOn, isFront = front) },
            onPresenceReceived = { uId, uName, status -> if (status == "offline") roomUsers.removeAll { it.id.equals(uId, true) } else upsertRemoteUser(uId, uName) },
            onMemberHelloReceived = { uId, uName, role, camOn, front, talking -> upsertRemoteUser(uId, uName, role = role, hasCam = camOn, isFront = front, isTalking = talking) },
            onMemberPermissionHelloReceived = { uId, canChange ->
                val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
                if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = canChange || roomUsers[idx].canChangeVideo)
            },
            onMemberAvatarHelloReceived = { uId, avatarUrl -> upsertRemoteUser(uId, "مشاهد", avatarUrl = avatarUrl) },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (preventShot) remoteProtectedRoomUsers[uId] = true else remoteProtectedRoomUsers.remove(uId)
                AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.isNotEmpty())
            },
            onCameraLayoutReceived = { modeStr, _, shapeStr ->
                try { cameraLayoutMode = YouTubeCameraLayoutMode.valueOf(modeStr) } catch (_: Throwable) {}
                try { cameraBoxShape = CameraBoxShape.valueOf(shapeStr) } catch (_: Throwable) {}
            },
            onVideoAudioShareStateReceived = { shared, _ -> MediaStreamPlaybackHolder.applyRemoteVideoAudioShared(shared) },
            onSubtitleStateReceived = { subUrl, subLabel, subLang, subOffsetMs, subTimeScale, subEnabled, subEmbedded ->
                if (!isHost && M3uSubtitleManager.style.syncWithRoom) {
                    M3uSubtitleManager.applyRemoteRoomSubtitle(
                        url = subUrl,
                        label = subLabel,
                        lang = subLang,
                        remoteOffsetMs = subOffsetMs,
                        remoteTimeScale = subTimeScale,
                        remoteEnabled = subEnabled,
                        isEmbeddedHls = subEmbedded,
                        videoDurationSec = MediaStreamPlaybackHolder.totalDurationSec
                    )
                }
            },
            onRoomClosed = { Toast.makeText(context, "تم إغلاق الغرفة من قبل المشرف", Toast.LENGTH_LONG).show(); exitRoomCleanly() }
        )
    }

    LaunchedEffect(roomId) {
        M3uSubtitleManager.ensurePrefsLoaded(context)
    }

    LaunchedEffect(currentStreamUrl, MediaStreamPlaybackHolder.currentMediaTitle) {
        val cleanUrl = currentStreamUrl.trim()
        val mediaTitle = MediaStreamPlaybackHolder.currentMediaTitle.trim()
        if (cleanUrl.isNotBlank() && M3uSubtitleManager.isEnabled && M3uSubtitleManager.style.autoFetchEnabled) {
            M3uSubtitleManager.autoResolveForStream(
                context = context,
                streamUrl = cleanUrl,
                rawTitle = mediaTitle,
                videoDurationSec = MediaStreamPlaybackHolder.totalDurationSec,
                isLive = MediaStreamPlaybackHolder.isLiveStream
            ) { picked ->
                if (hasPlaybackPermission && M3uSubtitleManager.style.syncWithRoom && picked.sourceName != "ملف محلي") {
                    syncSocket.broadcastSubtitleState(picked.url, picked.label, picked.lang, M3uSubtitleManager.offsetMs, M3uSubtitleManager.timeScale, true, picked.isEmbeddedHls)
                }
            }
        }
    }

    LaunchedEffect(totalDurationSec) {
        if (totalDurationSec > 120f && M3uSubtitleManager.cues.isNotEmpty()) {
            M3uSubtitleManager.refreshSyncAdvice(totalDurationSec)
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            isCameraActive = true; hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
        }
    }
    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        if (perms[Manifest.permission.RECORD_AUDIO] == true) {
            hasJoinedZegoAudio = true; isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        }
    }
    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || isStealthMode) return@rememberLauncherForActivityResult
        isSendingImage = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) { withContext(Dispatchers.Main) { isSendingImage = false }; return@launch }
                CloudflareClient.uploadMediaFile(context, bytes, "m3u_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                    coroutineScope.launch(Dispatchers.Main) {
                        isSendingImage = false
                        if (ok && !r2Url.isNullOrBlank()) {
                            chatMessages.add(YouTubeChatMessage("m3i_${System.currentTimeMillis()}", currentUserName, "📷 صورة", "الآن", true, imageUrl = r2Url))
                            syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                        }
                    }
                }
            } catch (_: Exception) { withContext(Dispatchers.Main) { isSendingImage = false } }
        }
    }

    fun applyCapturedStreamToRoomPlayer(item: M3uCapturedStreamItem) {
        val cleanUrl = item.url.trim()
        if (cleanUrl.isBlank()) return
        m3uUrlInput = cleanUrl
        val streamTitle = item.title.ifBlank { "بث ${item.formatLabel}" }
        val newChannel = ParsedM3uChannel(
            id = "web_${cleanUrl.hashCode()}",
            name = streamTitle,
            streamUrl = cleanUrl,
            groupTitle = "ملتقط من الويب"
        )
        if (parsedChannels.none { it.streamUrl == cleanUrl }) {
            parsedChannels.add(0, newChannel)
        }
        lastLocalChannelSwitchAt = System.currentTimeMillis()
        lastServerStreamUrl = cleanUrl
        val effReferer = item.referer.ifBlank { VlessWsProxyEngine.resolveOriginFromUrl(cleanUrl).let { if (it.isNotBlank()) "$it/" else "" } }
        val effOrigin = item.origin.ifBlank { VlessWsProxyEngine.resolveOriginFromUrl(effReferer) }
        val effUa = item.userAgent.ifBlank { M3U_SNIFFER_USER_AGENT }
        val effVlessNodeId = item.requiredVlessNodeId.ifBlank { VlessWsProxyEngine.getActiveVlessNode()?.id.orEmpty() }
        VlessWsProxyEngine.setStreamHeaders(
            cleanUrl,
            VlessWsProxyEngine.StreamRequestHeaders(
                referer = effReferer,
                origin = effOrigin,
                userAgent = effUa,
                cookie = item.localCookie,
                vlessNodeId = effVlessNodeId
            )
        )
        MediaStreamPlaybackHolder.selectAndLoadStream(
            context = context,
            roomId = zegoRoomId,
            streamUrl = cleanUrl,
            title = streamTitle,
            autoPlay = true,
            forceReload = true,
            liveHint = if (item.isLive) true else if (item.durationSec != null && item.durationSec > 0L) false else null,
            referer = effReferer,
            origin = effOrigin,
            userAgent = effUa,
            localCookie = item.localCookie,
            requiredVlessNodeId = effVlessNodeId
        )
        if (hasPlaybackPermission) {
            CloudflareClient.updateM3uRoomStream(context, zegoRoomId, cleanUrl, streamTitle)
            // Only share non-secret headers & vlessNodeId (never Cookie or UUID!)
            syncSocket.broadcastMovieChange(
                streamUrl = cleanUrl,
                title = streamTitle,
                posterUrl = "",
                referer = effReferer,
                origin = effOrigin,
                userAgent = effUa,
                vlessNodeId = effVlessNodeId
            )
        }
        activeSubTab = M3uRoomSubTab.PLAYER
        showGoogleWebBrowser = false
        if (M3uSubtitleManager.isEnabled && M3uSubtitleManager.style.autoFetchEnabled) {
            M3uSubtitleManager.autoResolveForStream(
                context = context,
                streamUrl = cleanUrl,
                rawTitle = streamTitle,
                videoDurationSec = item.durationSec?.toFloat() ?: MediaStreamPlaybackHolder.totalDurationSec,
                isLive = item.isLive,
                forceReload = true
            ) { picked ->
                if (hasPlaybackPermission && M3uSubtitleManager.style.syncWithRoom && picked.sourceName != "ملف محلي") {
                    syncSocket.broadcastSubtitleState(picked.url, picked.label, picked.lang, M3uSubtitleManager.offsetMs, M3uSubtitleManager.timeScale, true, picked.isEmbeddedHls)
                }
            }
        }
        Toast.makeText(context, "تم تحويل الفيديو إلى المشغل (${item.formatLabel})", Toast.LENGTH_SHORT).show()
    }

    fun stopAudioNote(send: Boolean) {
        if (!isRecordingAudioNote) return
        val dur = audioRecordSeconds.coerceAtLeast(1)
        isRecordingAudioNote = false
        try { roomMediaRecorder?.stop() } catch (_: Exception) {}
        try { roomMediaRecorder?.release() } catch (_: Exception) {}
        roomMediaRecorder = null
        val outFile = roomAudioFile
        roomAudioFile = null
        if (send && outFile != null && outFile.exists() && outFile.length() > 800L) {
            isSendingAudioNote = true
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = outFile.readBytes()
                    CloudflareClient.uploadMediaFile(context, bytes, "m3u_voice_${System.currentTimeMillis()}.m4a", "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(YouTubeChatMessage("m3v_${System.currentTimeMillis()}", currentUserName, "🎤 رسالة صوتية", "الآن", true, audioUrl = r2Url, audioDurationSec = dur))
                                syncSocket.broadcastChatMessage("[AUDIO]:$r2Url|$dur")
                            }
                        }
                    }
                } catch (_: Exception) { withContext(Dispatchers.Main) { isSendingAudioNote = false } }
                finally { try { outFile.delete() } catch (_: Exception) {} }
            }
        } else { try { outFile?.delete() } catch (_: Exception) {} }
    }

    fun startAudioNote() {
        if (isRecordingAudioNote || isStealthMode) return
        if (isIntercomTalking) { isIntercomTalking = false; try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}; syncSocket.broadcastVoiceState(false, 0.15f) }
        try {
            val dir = File(context.cacheDir, "room_voice_notes").apply { mkdirs() }
            val outFile = File(dir, "m3u_voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            rec.apply { setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setAudioEncodingBitRate(96000); setAudioSamplingRate(44100); setOutputFile(outFile.absolutePath); prepare(); start() }
            roomMediaRecorder = rec; roomAudioFile = outFile; audioRecordSeconds = 0; isRecordingAudioNote = true
        } catch (_: Exception) { isRecordingAudioNote = false }
    }

    val voiceNotePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startAudioNote() }
    LaunchedEffect(isRecordingAudioNote) { while (isRecordingAudioNote) { delay(1000); audioRecordSeconds++; if (audioRecordSeconds >= 120) stopAudioNote(true) } }

    fun toggleCamera() {
        if (isStealthMode) return
        if (isCameraActive) { isCameraActive = false; ZegoCallManager.stopWatchPartyCamera(); syncSocket.broadcastCameraState(false, isFrontCamera) }
        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            isCameraActive = true; hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
        } else cameraPermLauncher.launch(Manifest.permission.CAMERA)
    }

    fun setTalking(talk: Boolean) {
        if (isStealthMode) { isIntercomTalking = false; return }
        if (talk && myMemberRecord?.isMutedVoice == true) { Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show(); return }
        if (talk) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED else true
            if (!hasMic) {
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBt && !hasRequestedBtConnectThisSession) { needed.add(Manifest.permission.BLUETOOTH_CONNECT); hasRequestedBtConnectThisSession = true }
                audioPermLauncher.launch(needed.toTypedArray()); return
            }
            hasJoinedZegoAudio = true; isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        } else {
            isIntercomTalking = false; if (hasJoinedZegoAudio) try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
    }

    var roomPermissionsReady by remember(zegoRoomId) {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val entryPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { roomPermissionsReady = true }
    LaunchedEffect(zegoRoomId, accessVerified) {
        if (!accessVerified) return@LaunchedEffect
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !hasCam) entryPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)) else roomPermissionsReady = true
        syncSocket.connect()
        if (!isStealthMode) {
            delay(350)
            val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "مشاهد"
            syncSocket.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
        }
    }
    LaunchedEffect(zegoRoomId, accessVerified, roomPermissionsReady) {
        if (!accessVerified || !roomPermissionsReady || isRoomDisposed) return@LaunchedEffect
        hasJoinedZegoAudio = true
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
            textureViewRefHolder.set(null)
            webViewRefHolder.set(null)
            val act = context as? android.app.Activity
            val trulyExitingActivity = act != null && act.isFinishing && !act.isChangingConfigurations
            if (isRoomDisposed || trulyExitingActivity) {
                remoteProtectedRoomUsers.clear()
                AppSettingsManager.setRemoteRoomProtection(context, false)
                try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
                try { roomMediaRecorder?.release() } catch (_: Throwable) {}
                roomMediaRecorder = null
                MediaStreamPlaybackHolder.releaseRoom(context.applicationContext, zegoRoomId)
                try { syncSocket.disconnect() } catch (_: Throwable) {}
                try { ZegoCallManager.stopWatchPartyCamera(); ZegoCallManager.stopPublishingAudio(); ZegoCallManager.endCall(context.applicationContext, zegoRoomId); RealVoipEngine.stopVoipSession(context.applicationContext, zegoRoomId) } catch (_: Throwable) {}
            }
        }
    }

    fun selectChannel(ch: ParsedM3uChannel) {
        if (!hasPlaybackPermission) {
            Toast.makeText(context, "تغيير القناة متاح لصاحب الغرفة أو من يمنحه الإذن 🔒", Toast.LENGTH_SHORT).show()
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        lastLocalChannelSwitchAt = System.currentTimeMillis()
        lastServerStreamUrl = ch.streamUrl.trim()
        MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, ch.streamUrl, ch.name, ch.logoUrl, autoPlay = true)
        CloudflareClient.updateM3uRoomStream(context, zegoRoomId, ch.streamUrl, ch.name)
        syncSocket.broadcastMovieChange(ch.streamUrl, ch.name, ch.logoUrl)
    }

    BackHandler {
        when {
            isFullscreenPlay -> isFullscreenPlay = false
            showSubtitleStudio -> showSubtitleStudio = false
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            selectedUserId != null -> selectedUserId = null
            activeSubTab != M3uRoomSubTab.PLAYER -> activeSubTab = M3uRoomSubTab.PLAYER
            else -> isExitConfirmDialogOpen = true
        }
    }

    val isDark = isAppInDarkTheme()
    val roomTokens = appTokens()
    val roomScreenBg = if (roomTokens.isBlueGlass) Color.Transparent else if (isDark) DarkBg else if (AppSettingsManager.bgThemeState.value == "default") Color(0xFFF4F8FD) else getAppScreenBackground()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == M3uRoomSubTab.CHAT
        val playerHeight by animateDpAsState(targetValue = if (isPlayerExpanded && !isKeyboardOpen) 286.dp else 212.dp, animationSpec = tween(220), label = "m3u_player_height")

        Box(modifier = Modifier.fillMaxSize().background(roomScreenBg).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SharedMediaRoomHeader(roomTitle = roomTitle.ifBlank { "غرفة M3U الخاصة" }, isDark = isDark) { isExitConfirmDialogOpen = true }
                Spacer(modifier = Modifier.height(4.dp))

                if (!isFullscreenPlay) {
                    SharedMediaStreamPlayerBox(
                        roomId = zegoRoomId,
                        playerHeight = playerHeight,
                        emptyIcon = Icons.Default.PlaylistPlay,
                        emptyTitle = "بانتظار تشغيل البث أو اختيار قناة",
                        emptySubtitle = if (isAdmin) "اختر قناة من القائمة أو حدّث ملف M3U / TS / MP4" else "بانتظار قيام الإدارة بتشغيل القناة أو الفيديو...",
                        loadingLabel = "جاري تحميل البث المباشر...",
                        hasPlaybackPermission = hasPlaybackPermission,
                        isWebViewMounted = isWebViewMounted,
                        isRoomDisposed = isRoomDisposed,
                        isDark = isDark,
                        webViewRefHolder = webViewRefHolder,
                        textureViewRefHolder = textureViewRefHolder,
                        enableSubtitles = true
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(playerHeight)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(34.dp))
                    }
                }

                if (!isCompactChatTyping) {
                    Spacer(modifier = Modifier.height(5.dp))
                    val isLocalVolMuted = MediaStreamPlaybackHolder.userVolume <= 0.01f
                    SharedMediaPortraitQuickBar(
                        isPlaying = isPlaying,
                        isMuted = isLocalVolMuted,
                        isExpanded = isPlayerExpanded,
                        isDark = isDark,
                        onFullscreenClick = { isFullscreenPlay = true },
                        onTogglePlayPause = if (hasPlaybackPermission) ({
                            val next = !isPlaying
                            MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                            syncSocket.broadcastPlaybackState(next, currentPositionSec)
                        }) else null,
                        onToggleMute = {
                            MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                        },
                        onToggleExpand = { isPlayerExpanded = !isPlayerExpanded }
                    )
                }

                val anySpeaking = roomUsers.any { it.isSpeaking } || isIntercomTalking
                val activeCamCount = roomUsers.count { it.hasCameraActive }

                AnimatedVisibility(visible = !isCompactChatTyping) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(7.dp))
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = if (isDark) DarkSurface else Color.White,
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.PlaylistPlay, "القنوات", activeSubTab == M3uRoomSubTab.PLAYER, isDark = isDark) { activeSubTab = M3uRoomSubTab.PLAYER } }
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.ChatBubbleOutline, "الدردشة", activeSubTab == M3uRoomSubTab.CHAT, badgeCount = unreadChatCount, isDark = isDark) { activeSubTab = M3uRoomSubTab.CHAT } }
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.Videocam, "الكاميرات", activeSubTab == M3uRoomSubTab.CAMERAS, badgeCount = activeCamCount, isDark = isDark) { activeSubTab = M3uRoomSubTab.CAMERAS } }
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.RecordVoiceOver, "الصوت", activeSubTab == M3uRoomSubTab.INTERCOM, showLiveDot = anySpeaking, isDark = isDark) { activeSubTab = M3uRoomSubTab.INTERCOM } }
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.PeopleOutline, "الأعضاء", activeSubTab == M3uRoomSubTab.USERS, badgeCount = roomUsers.size, isDark = isDark) { activeSubTab = M3uRoomSubTab.USERS } }
                                Box(Modifier.weight(1f), Alignment.Center) { YouTubeDockIconButton(Icons.Default.Settings, "الضبط", activeSubTab == M3uRoomSubTab.SETTINGS, isDark = isDark) { activeSubTab = M3uRoomSubTab.SETTINGS } }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        M3uRoomSubTab.PLAYER -> {
                            val groups = remember(parsedChannels.toList()) { listOf("الكل") + parsedChannels.map { it.groupTitle }.filter { it.isNotBlank() }.distinct() }
                            val filteredChannels = remember(parsedChannels.toList(), channelSearchQuery, selectedGroup) {
                                val q = channelSearchQuery.trim()
                                parsedChannels.filter { c ->
                                    (selectedGroup == "الكل" || c.groupTitle == selectedGroup) &&
                                        (q.isEmpty() || c.name.contains(q, true) || c.groupTitle.contains(q, true))
                                }
                            }
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val searchTok = appTokens()
                                    Surface(shape = RoundedCornerShape(18.dp), color = searchTok.surface, border = BorderStroke(1.1.dp, searchTok.border), shadowElevation = 1.5.dp, modifier = Modifier.weight(1f)) {
                                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(modifier = Modifier.size(30.dp).background(searchTok.primarySoft, CircleShape), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.Search, contentDescription = null, tint = searchTok.primary, modifier = Modifier.size(16.dp))
                                            }
                                            BasicTextField(
                                                value = channelSearchQuery,
                                                onValueChange = { channelSearchQuery = it },
                                                singleLine = true,
                                                textStyle = TextStyle(fontSize = 12.5.sp, fontFamily = TajawalFontFamily, color = searchTok.textPrimary, fontWeight = FontWeight.Medium),
                                                cursorBrush = SolidColor(searchTok.primary),
                                                modifier = Modifier.weight(1f),
                                                decorationBox = { inner ->
                                                    if (channelSearchQuery.isEmpty()) Text("ابحث داخل القنوات (${parsedChannels.size})...", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = searchTok.textSecondary)
                                                    inner()
                                                }
                                            )
                                            if (channelSearchQuery.isNotEmpty()) {
                                                IconButton(onClick = { channelSearchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                                    Icon(Icons.Default.Close, contentDescription = "مسح", tint = searchTok.textSecondary, modifier = Modifier.size(15.dp))
                                                }
                                            }
                                            Surface(
                                                onClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                                shape = RoundedCornerShape(50),
                                                color = Color.Transparent,
                                                shadowElevation = 2.dp,
                                                modifier = Modifier.height(33.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .background(Brush.horizontalGradient(listOf(searchTok.primaryLight, searchTok.primaryDark)), RoundedCornerShape(50))
                                                        .padding(horizontal = 14.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("بحث", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                                }
                                            }
                                        }
                                    }
                                    if (isAdmin || isHost) {
                                        Surface(
                                            onClick = { showAdminPlaylistBox = !showAdminPlaylistBox },
                                            shape = CircleShape,
                                            color = if (showAdminPlaylistBox) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.EditNote, contentDescription = "تحرير M3U", tint = if (showAdminPlaylistBox) Color.White else Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = (isAdmin || isHost) && showAdminPlaylistBox) {
                                    Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = m3uUrlInput,
                                                onValueChange = { m3uUrlInput = it },
                                                placeholder = { Text("رابط M3U / M3U8 / TS / MP4", fontSize = 11.5.sp, fontFamily = TajawalFontFamily) },
                                                trailingIcon = {
                                                    IconButton(onClick = {
                                                        runCatching {
                                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                            if (clip.isNotBlank()) m3uUrlInput = clip.trim()
                                                        }
                                                    }, modifier = Modifier.size(28.dp)) {
                                                        Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = Color(0xFF2563EB), modifier = Modifier.size(16.dp))
                                                    }
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = m3uRawInput,
                                                onValueChange = { m3uRawInput = it },
                                                placeholder = { Text("أو ألصق نص #EXTM3U...", fontSize = 11.5.sp, fontFamily = TajawalFontFamily) },
                                                minLines = 2,
                                                maxLines = 3,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = {
                                                        applyParsedPlaylistOrDirect(m3uUrlInput, m3uRawInput, roomTitle)
                                                        CloudflareClient.updateM3uRoomStream(context, zegoRoomId, m3uUrlInput.trim(), roomTitle, m3uRawInput.takeIf { it.isNotBlank() })
                                                        if (m3uUrlInput.isNotBlank()) syncSocket.broadcastMovieChange(m3uUrlInput.trim(), roomTitle, "")
                                                        showAdminPlaylistBox = false
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                                    modifier = Modifier.weight(1f).height(38.dp)
                                                ) { Text("تحديث وتشغيل", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White) }
                                                OutlinedButton(
                                                    onClick = {
                                                        showSavedPlaylistsDialog = true
                                                        CloudflareClient.fetchAdminM3uPlaylists(context) { savedPlaylists.clear(); savedPlaylists.addAll(it) }
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.height(38.dp)
                                                ) { Text("القوائم", fontSize = 11.5.sp, fontFamily = TajawalFontFamily) }
                                            }
                                        }
                                    }
                                }

                                if (groups.size > 1) {
                                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        itemsIndexed(groups) { _, grp ->
                                            val isSel = selectedGroup == grp
                                            Surface(onClick = { selectedGroup = grp }, shape = RoundedCornerShape(14.dp), color = if (isSel) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White), border = BorderStroke(1.dp, if (isSel) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD)))) {
                                                Text(grp, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isSel) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)), modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                            }
                                        }
                                    }
                                }

                                // Collapsible Captured Video Links Panel inside Channels Tab
                                val chValidCaptured = browserCapturedStreams.filter { isCapturedAudioAndVideoValid(it) }
                                val chShortCapturedCount = chValidCaptured.count {
                                    !it.isLive && it.durationSec != null && it.durationSec > 0L && it.durationSec < 600L
                                }
                                val chDisplayCaptured = chValidCaptured
                                    .filter { settingsShowShortCaptured || it.isLive || it.durationSec == null || it.durationSec >= 600L }
                                    .sortedWith(
                                        compareByDescending<M3uCapturedStreamItem> { (it.durationSec ?: 0L) >= 600L || it.isLive }
                                            .thenByDescending { it.heightPx }
                                            .thenByDescending { it.durationSec ?: 0L }
                                    )
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                                Text(
                                                    text = "الروابط الملتقطة (${chDisplayCaptured.size})",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                if (showChannelsCapturedSection && (chShortCapturedCount > 0 || settingsShowShortCaptured)) {
                                                    Surface(
                                                        onClick = { settingsShowShortCaptured = !settingsShowShortCaptured },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = if (!settingsShowShortCaptured) Color(0xFF2563EB).copy(alpha = 0.12f) else Color(0xFFF59E0B).copy(alpha = 0.16f),
                                                        border = BorderStroke(1.dp, if (!settingsShowShortCaptured) Color(0xFF2563EB).copy(alpha = 0.35f) else Color(0xFFF59E0B))
                                                    ) {
                                                        Text(
                                                            text = if (!settingsShowShortCaptured) "عرض <10د ($chShortCapturedCount)" else "فوق 10د فقط",
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (!settingsShowShortCaptured) Color(0xFF2563EB) else Color(0xFFD97706),
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                                if (showChannelsCapturedSection && browserCapturedStreams.isNotEmpty()) {
                                                    Surface(
                                                        onClick = {
                                                            browserCapturedStreams.clear()
                                                            browserRejectedUrls.clear()
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = Color(0xFFEF4444).copy(alpha = 0.12f),
                                                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.3f))
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.DeleteSweep,
                                                            contentDescription = "تنظيف القائمة",
                                                            tint = Color(0xFFDC2626),
                                                            modifier = Modifier.padding(5.dp).size(14.dp)
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    onClick = { showGoogleWebBrowser = true },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = Color(0xFF2563EB).copy(alpha = 0.12f),
                                                    border = BorderStroke(1.dp, Color(0xFF2563EB).copy(alpha = 0.35f))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(Icons.Default.Public, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(12.dp))
                                                        Text("المتصفح", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB))
                                                    }
                                                }
                                                Surface(
                                                    onClick = { showChannelsCapturedSection = !showChannelsCapturedSection },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (showChannelsCapturedSection) {
                                                        Color(0xFF2563EB)
                                                    } else if (isDark) {
                                                        DarkSurfaceVariant
                                                    } else {
                                                        Color(0xFFF1F5F9)
                                                    },
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (showChannelsCapturedSection) Color(0xFF2563EB) else if (isDark) DarkBorder else Color(0xFFCBD5E1)
                                                    )
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = if (showChannelsCapturedSection) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showChannelsCapturedSection) "إخفاء" else "إظهار",
                                                            tint = if (showChannelsCapturedSection) Color.White else Color(0xFF2563EB),
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                        Text(
                                                            text = if (showChannelsCapturedSection) "إخفاء" else "إظهار",
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (showChannelsCapturedSection) Color.White else Color(0xFF2563EB)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        AnimatedVisibility(visible = showChannelsCapturedSection) {
                                            if (chDisplayCaptured.isEmpty()) {
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        text = if (chShortCapturedCount > 0) {
                                                            "توجد $chShortCapturedCount روابط أقل من 10 دقائق — اضغط «عرض <10د» لإظهارها"
                                                        } else {
                                                            "لا توجد روابط ملتقطة بعد. افتح متصفح الويب وشغّل الفيديو لالتقاط الروابط وعرضها هنا."
                                                        },
                                                        fontSize = 10.5.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                    )
                                                }
                                            } else {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 210.dp)
                                                        .verticalScroll(rememberScrollState()),
                                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    chDisplayCaptured.take(25).forEach { stream ->
                                                        val isActiveCaptured = currentStreamUrl.equals(stream.url, ignoreCase = true)
                                                        Surface(
                                                            shape = RoundedCornerShape(12.dp),
                                                            color = if (isActiveCaptured) {
                                                                if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.32f) else Color(0xFFEFF6FF)
                                                            } else {
                                                                if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
                                                            },
                                                            border = BorderStroke(
                                                                1.dp,
                                                                if (isActiveCaptured) Color(0xFF2563EB) else if (isDark) DarkBorder else Color(0xFFE2E8F0)
                                                            ),
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Column(
                                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                                verticalArrangement = Arrangement.spacedBy(5.dp)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                                ) {
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF2563EB).copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = stream.formatLabel,
                                                                            fontSize = 9.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            color = Color(0xFF2563EB),
                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                    if (stream.resolutionLabel.isNotBlank()) {
                                                                        Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF7C3AED).copy(alpha = 0.14f)) {
                                                                            Text(
                                                                                text = stream.resolutionLabel,
                                                                                fontSize = 9.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = if (isDark) Color(0xFFC4B5FD) else Color(0xFF6D28D9),
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                            )
                                                                        }
                                                                    }
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF0EA5E9).copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = if (!stream.probeCompleted) "جاري الفحص..." else formatCapturedDuration(stream.durationSec, stream.isLive),
                                                                            fontSize = 9.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            fontFamily = TajawalFontFamily,
                                                                            color = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1),
                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF10B981).copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = if (stream.hasAudio == true && stream.hasVideo == true) "صوت وصورة ✓" else "صوت وصورة",
                                                                            fontSize = 8.5.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            fontFamily = TajawalFontFamily,
                                                                            color = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                }
                                                                if (stream.title.isNotBlank()) {
                                                                    Text(
                                                                        text = stream.title,
                                                                        fontSize = 10.5.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        fontFamily = TajawalFontFamily,
                                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                                Text(
                                                                    text = stream.url,
                                                                    fontSize = 9.5.sp,
                                                                    color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    horizontalArrangement = Arrangement.End,
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    Surface(
                                                                        onClick = { copyCapturedStreamUrl(context, stream.url) },
                                                                        shape = RoundedCornerShape(8.dp),
                                                                        color = if (isDark) DarkSurface else Color.White,
                                                                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1))
                                                                    ) {
                                                                        Row(
                                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                                            verticalAlignment = Alignment.CenterVertically,
                                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                                        ) {
                                                                            Icon(Icons.Default.ContentCopy, contentDescription = "نسخ الرابط", tint = Color(0xFF2563EB), modifier = Modifier.size(12.dp))
                                                                            Text("نسخ الرابط", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB))
                                                                        }
                                                                    }
                                                                    Spacer(modifier = Modifier.width(6.dp))
                                                                    Surface(
                                                                        onClick = { applyCapturedStreamToRoomPlayer(stream) },
                                                                        shape = RoundedCornerShape(8.dp),
                                                                        color = if (isActiveCaptured) Color(0xFF10B981) else Color(0xFF2563EB)
                                                                    ) {
                                                                        Row(
                                                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                                            verticalAlignment = Alignment.CenterVertically,
                                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                                        ) {
                                                                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                                                                            Text(
                                                                                text = if (isActiveCaptured) "يعمل الآن" else "تشغيل بالمشغل",
                                                                                fontSize = 9.5.sp,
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
                                    }
                                }

                                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    itemsIndexed(filteredChannels, key = { idx, item -> "${item.id}_${item.streamUrl}_$idx" }) { _, ch ->
                                        val isCurrent = ch.streamUrl == currentStreamUrl
                                        Surface(
                                            onClick = { selectChannel(ch) },
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (isCurrent) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                                            border = BorderStroke(if (isCurrent) 1.5.dp else 1.dp, if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))),
                                            shadowElevation = if (isCurrent) 2.dp else 0.5.dp,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(modifier = Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(11.dp)).background(if (isDark) DarkSurfaceVariant else Color(0xFFF1F5F9)), contentAlignment = Alignment.Center) {
                                                    if (ch.logoUrl.isNotBlank()) AsyncImage(model = ch.logoUrl, contentDescription = ch.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                                    else Icon(Icons.Default.LiveTv, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(ch.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (isCurrent) Color(0xFF2563EB) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)))
                                                    Text(ch.groupTitle, fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF64748B), maxLines = 1)
                                                }
                                                Icon(if (isCurrent) Icons.Default.Equalizer else Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        M3uRoomSubTab.CHAT -> {
                            val isChatMuted = isStealthMode || (roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.isMutedChat == true)
                            SharedMediaChatPanel(
                                messages = chatMessages,
                                chatListState = chatListState,
                                chatInputText = chatInputText,
                                onChatInputChange = { chatInputText = it },
                                isCompactChatTyping = isCompactChatTyping,
                                isStealthMode = isStealthMode,
                                isChatMuted = isChatMuted,
                                isRecordingAudioNote = isRecordingAudioNote,
                                audioRecordSeconds = audioRecordSeconds,
                                isSendingImage = isSendingImage,
                                isSendingAudioNote = isSendingAudioNote,
                                isIntercomTalking = isIntercomTalking,
                                isDark = isDark,
                                onSendText = { txt ->
                                    chatMessages.add(YouTubeChatMessage("m3c_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, txt, "الآن", true))
                                    syncSocket.broadcastChatMessage(txt)
                                    chatInputText = ""
                                },
                                onSendEmoji = { emoji ->
                                    chatMessages.add(YouTubeChatMessage("m3c_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, emoji, "الآن", true))
                                    syncSocket.broadcastChatMessage(emoji)
                                },
                                onPickImage = { imagePickerLauncher.launch("image/*") },
                                onStartAudioNote = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAudioNote()
                                    else voiceNotePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onStopAudioNote = { send -> stopAudioNote(send) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) }
                            )
                        }

                        M3uRoomSubTab.CAMERAS -> {
                            val meUser = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) } ?: YouTubeRoomUser(currentUserId, currentUserName, if (isHost) "مضيف الغرفة 👑" else "مشاهد", isHost = isHost, avatarUrl = currentUserAvatar)
                            val camEntries = remember(roomUsers.toList(), isStealthMode) {
                                val list = mutableListOf<YouTubeRoomUser>()
                                if (!isStealthMode) list.add(meUser)
                                list.addAll(roomUsers.filter { !it.id.equals(currentUserId, true) })
                                list.distinctBy { it.id.lowercase() }
                            }
                            SharedMediaCamerasPanel(
                                allCameraEntries = camEntries,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                isCameraActive = isCameraActive,
                                isFrontCamera = isFrontCamera,
                                isIntercomTalking = isIntercomTalking,
                                isMyVoiceModMuted = myMemberRecord?.isMutedVoice == true,
                                cameraBoxShape = cameraBoxShape,
                                cameraLayoutMode = cameraLayoutMode,
                                individuallyExpandedUserId = individuallyExpandedUserId,
                                locallyMutedAudioIds = locallyMutedAudioIds,
                                isCameraSettingsOpen = isCameraSettingsOpen,
                                onToggleCameraSettings = { isCameraSettingsOpen = !isCameraSettingsOpen },
                                onToggleLocalCamera = { toggleCamera() },
                                onFlipLocalCamera = {
                                    isFrontCamera = !isFrontCamera
                                    if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                    syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
                                },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onSelectLayoutMode = { mode -> cameraLayoutMode = mode; individuallyExpandedUserId = null; syncSocket.broadcastCameraLayout(mode.name, cameraBoxSize.name, cameraBoxShape.name) },
                                onSelectBoxShape = { shape -> cameraBoxShape = shape; syncSocket.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, shape.name) },
                                onSelectIndividualExpand = { individuallyExpandedUserId = it }
                            )
                        }

                        M3uRoomSubTab.INTERCOM -> {
                            SharedMediaIntercomPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                zegoAudioRoomId = zegoRoomId,
                                roomTypeTag = "m3u",
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isDark = isDark,
                                isMutedByMod = myMemberRecord?.isMutedVoice == true,
                                isIntercomTalking = isIntercomTalking,
                                isPushToTalkMode = isPushToTalkMode,
                                isIntercomLoudspeaker = isIntercomLoudspeaker,
                                isNoiseSuppressionEnabled = isNoiseSuppressionEnabled,
                                isEchoCancellationEnabled = isEchoCancellationEnabled,
                                isAutoGainControlEnabled = isAutoGainControlEnabled,
                                micSensitivity = micSensitivity,
                                shareVideoAudioEnabled = shareVideoAudioEnabled,
                                onTogglePushToTalk = { isPushToTalkMode = !isPushToTalkMode; if (isPushToTalkMode && isIntercomTalking) setTalking(false) },
                                onToggleLoudspeaker = { isIntercomLoudspeaker = it },
                                onSetTalkingState = { setTalking(it) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onMicSensitivityChange = { micSensitivity = it },
                                onNoiseSuppressionChange = { isNoiseSuppressionEnabled = it },
                                onEchoCancellationChange = { isEchoCancellationEnabled = it },
                                onAutoGainChange = { isAutoGainControlEnabled = it },
                                onShareVideoAudioChange = { enabled ->
                                    if (!isHost && !isAppOwner) Toast.makeText(context, "متاح لمضيف الغرفة فقط 🔒", Toast.LENGTH_SHORT).show()
                                    else {
                                        val ok = MediaStreamPlaybackHolder.applyShareVideoAudio(enabled)
                                        if (ok) syncSocket.broadcastVideoAudioShareState(enabled)
                                    }
                                }
                            )
                        }

                        M3uRoomSubTab.USERS -> {
                            SharedMediaUsersPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                selectedUserId = selectedUserId,
                                onSelectUserId = { selectedUserId = it },
                                onAction = { target, action ->
                                    val idx = roomUsers.indexOfFirst { it.id.equals(target.id, ignoreCase = true) }
                                    when (action) {
                                        "KICK" -> roomUsers.removeAll { it.id.equals(target.id, ignoreCase = true) }
                                        "SET_MODERATOR" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشرف 🛡️", canChangeVideo = true)
                                        "DEMOTE" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشاهد", canChangeVideo = false)
                                        "ALLOW_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = true)
                                        "RESTRICT_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = false)
                                        "MUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = true)
                                        "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = false)
                                        "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = true)
                                        "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = false)
                                    }
                                    syncSocket.broadcastMemberAction(target.id, action)
                                },
                                onGreetUser = { u ->
                                    val msg = "مرحباً يا ${u.name}! 👋"
                                    chatMessages.add(YouTubeChatMessage("m3g_${System.currentTimeMillis()}", currentUserName, msg, "الآن", true))
                                    syncSocket.broadcastChatMessage(msg)
                                    selectedUserId = null
                                },
                                onLeaveClick = { isExitConfirmDialogOpen = true },
                                onInviteFriendsClick = {
                                    isLoadingInviteFriends = true
                                    isInviteFriendsDialogOpen = true
                                    CloudflareClient.getFriendsList(context) { loaded ->
                                        friendsForInvite = loaded.filter { !it.isBlocked }
                                        isLoadingInviteFriends = false
                                    }
                                }
                            )
                        }

                        M3uRoomSubTab.SETTINGS -> {
                            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                // 1. Room Name & Identity Card
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                                Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                Text(roomTitle.ifBlank { "غرفة M3U الخاصة" }, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    onClick = { showGoogleWebBrowser = true },
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    shadowElevation = 4.dp,
                                                    border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                                                    modifier = Modifier.size(38.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(
                                                                Brush.linearGradient(
                                                                    listOf(Color(0xFF2563EB), Color(0xFF06B6D4), Color(0xFF10B981))
                                                                ),
                                                                CircleShape
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Public,
                                                            contentDescription = "متصفح الويب",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(19.dp)
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .align(Alignment.TopEnd)
                                                                .padding(4.dp)
                                                                .size(8.dp)
                                                                .clip(CircleShape)
                                                                .background(Color(0xFFFACC15))
                                                                .border(1.dp, Color.White, CircleShape)
                                                        )
                                                    }
                                                }
                                                Box {
                                                    Surface(
                                                        onClick = {
                                                            if (movieSites.isEmpty()) {
                                                                Toast.makeText(context, "لم تتم إضافة مواقع أفلام من تطبيق الأدمن بعد", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                showMovieSitesMenuNormal = true
                                                            }
                                                        },
                                                        shape = CircleShape,
                                                        color = if (movieSites.isNotEmpty()) Color(0xFF7C3AED).copy(alpha = 0.14f) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)),
                                                        border = BorderStroke(1.dp, if (movieSites.isNotEmpty()) Color(0xFFA855F7).copy(alpha = 0.65f) else (if (isDark) DarkBorder else Color(0xFFCBD5E1))),
                                                        modifier = Modifier.size(34.dp)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                                            Icon(
                                                                imageVector = Icons.Default.MovieFilter,
                                                                contentDescription = "مواقع الأفلام",
                                                                tint = if (movieSites.isNotEmpty()) Color(0xFFA855F7) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                            if (movieSites.size > 1) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .align(Alignment.TopEnd)
                                                                        .padding(4.dp)
                                                                        .size(7.dp)
                                                                        .clip(CircleShape)
                                                                        .background(Color(0xFF22C55E))
                                                                        .border(1.dp, Color.White, CircleShape)
                                                                )
                                                            }
                                                        }
                                                    }
                                                    DropdownMenu(
                                                        expanded = showMovieSitesMenuNormal,
                                                        onDismissRequest = { showMovieSitesMenuNormal = false }
                                                    ) {
                                                        movieSites.forEach { site ->
                                                            DropdownMenuItem(
                                                                text = {
                                                                    Text(
                                                                        text = site.name,
                                                                        fontFamily = TajawalFontFamily,
                                                                        fontSize = 13.sp,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                },
                                                                leadingIcon = {
                                                                    Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFFA855F7), modifier = Modifier.size(18.dp))
                                                                },
                                                                onClick = {
                                                                    showMovieSitesMenuNormal = false
                                                                    browserLastUrl = site.url
                                                                    isBrowserCaptureActive = true
                                                                    showGoogleWebBrowser = true
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (isHost) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9))
                                                ) {
                                                    Text(
                                                        text = if (isHost) "مضيف الغرفة 👑" else "عضو متصل 👤",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isHost) Color(0xFF2563EB) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text("معرّف الغرفة: $zegoRoomId • كود الانضمام: $roomCode", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF64748B))
                                    }
                                }

                                // 2. Playback Controls & Sleek Seek Bar above Pause Button
                                Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        val canSeekStream = !MediaStreamPlaybackHolder.isLiveStream && totalDurationSec > 1.5f
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.FastForward, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                Text("التحكم في التشغيل", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                            }
                                            Text(
                                                text = if (!canSeekStream && MediaStreamPlaybackHolder.isLiveStream) "بث مباشر 🔴" else "${formatStreamTime(displayPositionSec)} / ${formatStreamTime(totalDurationSec)}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2563EB)
                                            )
                                        }
                                        if (hasPlaybackPermission) {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Timeline,
                                                                contentDescription = null,
                                                                tint = Color(0xFF2563EB),
                                                                modifier = Modifier.size(15.dp)
                                                            )
                                                            Text(
                                                                text = "شريط التقديم والتأخير",
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = if (isDark) DarkTextSecondary else Color(0xFF475569)
                                                            )
                                                        }
                                                        Text(
                                                            text = if (canSeekStream) formatStreamTime(displayPositionSec) else "مباشر",
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (canSeekStream) Color(0xFF2563EB) else Color(0xFF94A3B8)
                                                        )
                                                    }
                                                    Slider(
                                                        value = if (canSeekStream) displayPositionSec.coerceIn(0f, totalDurationSec.coerceAtLeast(1f)) else 0f,
                                                        onValueChange = {
                                                            if (canSeekStream) {
                                                                isScrubbingVideoSlider = true
                                                                sliderScrubSec = it
                                                            }
                                                        },
                                                        onValueChangeFinished = {
                                                            if (canSeekStream) {
                                                                isScrubbingVideoSlider = false
                                                                MediaStreamPlaybackHolder.seekTo(sliderScrubSec)
                                                                syncSocket.broadcastPlaybackState(isPlaying, sliderScrubSec)
                                                            }
                                                        },
                                                        enabled = canSeekStream,
                                                        valueRange = 0f..totalDurationSec.coerceAtLeast(1f),
                                                        colors = SliderDefaults.colors(
                                                            thumbColor = Color(0xFF2563EB),
                                                            activeTrackColor = Color(0xFF2563EB),
                                                            inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE),
                                                            disabledThumbColor = Color(0xFF94A3B8),
                                                            disabledActiveTrackColor = Color(0xFF94A3B8),
                                                            disabledInactiveTrackColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
                                                        )
                                                    )
                                                }
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                                PlaybackControlButton(
                                                    Icons.Default.Replay10,
                                                    "-10 ثوانٍ",
                                                    if (canSeekStream) (if (isDark) DarkTextPrimary else Color(0xFF475569)) else Color(0xFF94A3B8)
                                                ) {
                                                    if (canSeekStream) {
                                                        val target = (displayPositionSec - 10f).coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
                                                        MediaStreamPlaybackHolder.seekTo(target)
                                                        syncSocket.broadcastPlaybackState(isPlaying, target)
                                                    }
                                                }
                                                PlaybackControlButton(if (isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (isPlaying) "إيقاف مؤقت" else "تشغيل", if (isPlaying) Color(0xFFDC2626) else Color(0xFF10B981), isLarge = true) {
                                                    val next = !isPlaying
                                                    MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                                                    syncSocket.broadcastPlaybackState(next, currentPositionSec)
                                                }
                                                PlaybackControlButton(
                                                    Icons.Default.Forward10,
                                                    "+10 ثوانٍ",
                                                    if (canSeekStream) (if (isDark) DarkTextPrimary else Color(0xFF475569)) else Color(0xFF94A3B8)
                                                ) {
                                                    if (canSeekStream) {
                                                        val target = (displayPositionSec + 10f).coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
                                                        MediaStreamPlaybackHolder.seekTo(target)
                                                        syncSocket.broadcastPlaybackState(isPlaying, target)
                                                    }
                                                }
                                                PlaybackControlButton(Icons.Default.Refresh, "إعادة التحميل", Color(0xFF2563EB)) {
                                                    if (currentStreamUrl.isNotBlank()) MediaStreamPlaybackHolder.selectAndLoadStream(context, zegoRoomId, currentStreamUrl, MediaStreamPlaybackHolder.currentMediaTitle, forceReload = true)
                                                }
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                                                    Text("التحكم في البث متاح لصاحب الغرفة أو الإدارة فقط", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF475569), modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                        SettingsSwitchRow("تكبير شاشة العرض", "توسيع إطار المشغل في الأعلى", isPlayerExpanded, isDark) { isPlayerExpanded = it }
                                        SettingsSwitchRow("تشغيل عبر بروكسي السحابة", "تفعيل البروكسي السحابي عند تعذر البث المباشر", MediaStreamPlaybackHolder.useCloudProxy, isDark) {
                                            MediaStreamPlaybackHolder.applyCloudProxyMode(context, it)
                                        }
                                        SettingsSwitchRow(
                                            "تفعيل الترجمة العربية",
                                            when {
                                                M3uSubtitleManager.isLoading -> "جاري التعرف على الفيلم ومزامنة الترجمة..."
                                                M3uSubtitleManager.isEnabled && M3uSubtitleManager.cues.isNotEmpty() -> "نشطة ومزامنة لحظياً (${M3uSubtitleManager.cues.size} سطر)"
                                                M3uSubtitleManager.isEnabled -> "مفعّلة — جاهزة للجلب التلقائي عند تشغيل فيلم"
                                                else -> "متوقفة تماماً — بدون أي حمل على المشغل"
                                            },
                                            M3uSubtitleManager.isEnabled,
                                            isDark
                                        ) { enabled ->
                                            M3uSubtitleManager.setSubtitleEnabled(context, enabled)
                                            if (enabled) {
                                                val cleanUrl = currentStreamUrl.trim()
                                                if (cleanUrl.isNotBlank() && M3uSubtitleManager.immutableCues.isEmpty()) {
                                                    M3uSubtitleManager.autoResolveForStream(
                                                        context = context,
                                                        streamUrl = cleanUrl,
                                                        rawTitle = MediaStreamPlaybackHolder.currentMediaTitle.trim(),
                                                        videoDurationSec = MediaStreamPlaybackHolder.totalDurationSec,
                                                        isLive = MediaStreamPlaybackHolder.isLiveStream,
                                                        forceReload = true
                                                    ) { picked ->
                                                        if (hasPlaybackPermission && M3uSubtitleManager.style.syncWithRoom && picked.sourceName != "ملف محلي") {
                                                            syncSocket.broadcastSubtitleState(picked.url, picked.label, picked.lang, M3uSubtitleManager.offsetMs, M3uSubtitleManager.timeScale, true, picked.isEmbeddedHls)
                                                        }
                                                    }
                                                } else if (hasPlaybackPermission && M3uSubtitleManager.style.syncWithRoom) {
                                                    M3uSubtitleManager.activeCandidate?.let { act ->
                                                        if (act.sourceName != "ملف محلي") {
                                                            syncSocket.broadcastSubtitleState(act.url, act.label, act.lang, M3uSubtitleManager.offsetMs, M3uSubtitleManager.timeScale, true, act.isEmbeddedHls)
                                                        }
                                                    }
                                                }
                                            } else if (hasPlaybackPermission && M3uSubtitleManager.style.syncWithRoom) {
                                                syncSocket.broadcastSubtitleState("", "", "", 0L, 1.0f, false, false)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { showSubtitleStudio = true },
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFBFDBFE)),
                                            modifier = Modifier.fillMaxWidth().height(40.dp)
                                        ) {
                                            Icon(Icons.Default.Subtitles, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(17.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (M3uSubtitleManager.cues.isNotEmpty() && M3uSubtitleManager.isEnabled)
                                                    "إعدادات استوديو الترجمة (الخط، اللون، المزامنة)"
                                                else
                                                    "استوديو الترجمة العربية (خط، لون، مزامنة)",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF2563EB)
                                            )
                                        }
                                        Column(modifier = Modifier.padding(top = 2.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Icon(
                                                        imageVector = if (videoVolume == 0f) Icons.Default.VolumeOff else if (videoVolume > 0.5f) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                                        contentDescription = null,
                                                        tint = Color(0xFF2563EB),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text("مستوى صوت البث", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                                }
                                                Text("${(videoVolume * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                                            }
                                            Slider(
                                                value = videoVolume,
                                                onValueChange = { MediaStreamPlaybackHolder.applyUserVolume(it) },
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
                                                )
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isDark) Color(0xFF052E16) else Color(0xFFF0FDF4),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF14532D) else Color(0xFFBBF7D0)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFF16A34A), modifier = Modifier.size(16.dp))
                                                Text("المزامنة الحقيقية نشطة: أي تغيير أو إيقاف يطبق فوراً على جميع المتواجدين.", fontSize = 10.sp, fontFamily = TajawalFontFamily, color = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D))
                                            }
                                        }
                                    }
                                }

                                // 3. Microphone Sensitivity Bar
                                MicrophoneSensitivitySliderCard(
                                    micSensitivity = micSensitivity,
                                    onSensitivityChange = {
                                        micSensitivity = it
                                        if (isIntercomTalking) syncSocket.broadcastVoiceState(true, ((it - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
                                    },
                                    isDark = isDark
                                )

                                if (isAdmin) {
                                    OutlinedButton(
                                        onClick = { showRoomMembersDialog = true },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, Color(0xFFBFDBFE)),
                                        modifier = Modifier.fillMaxWidth().height(44.dp)
                                    ) {
                                        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("إدارة الحسابات المصرحة (${roomInvitedIds.size})", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB))
                                    }
                                }

                                // 4. Exit Room Card
                                SharedMediaExitRoomSettingsCard(
                                    isHost = isHost,
                                    isStealthMode = isStealthMode,
                                    canDeleteRoom = isAdmin,
                                    isDark = isDark,
                                    onLeaveClick = { isExitConfirmDialogOpen = true },
                                    onDeleteRoomClick = {
                                        CloudflareClient.deleteM3uRoom(context, zegoRoomId) { ok ->
                                            if (ok) { Toast.makeText(context, "تم حذف وإنهاء الغرفة نهائياً", Toast.LENGTH_SHORT).show(); exitRoomCleanly() }
                                            else Toast.makeText(context, "تعذر حذف الغرفة", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRoomMembersDialog && isAdmin && zegoRoomId.isNotBlank()) {
        RegisteredAccountsPickerDialog(
            initialSelectedIds = roomInvitedIds.toList(),
            onDismiss = { showRoomMembersDialog = false },
            onConfirm = { picked ->
                CloudflareClient.updateM3uRoomMembers(context, zegoRoomId, picked) { ok, updated ->
                    showRoomMembersDialog = false
                    if (ok) {
                        roomInvitedIds.clear()
                        roomInvitedIds.addAll(updated?.invitedUserIds ?: picked)
                        RoomNavState.activeM3uInvitedIds = roomInvitedIds.toList()
                        Toast.makeText(context, "تمت إضافة الحسابات بنجاح", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showSavedPlaylistsDialog && isAdmin) {
        Dialog(onDismissRequest = { showSavedPlaylistsDialog = false }) {
            Surface(shape = RoundedCornerShape(20.dp), color = if (isDark) DarkSurface else Color.White, modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("قوائم M3U المحفوظة", fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                    LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(savedPlaylists, key = { it.id }) { pl ->
                            Surface(
                                onClick = {
                                    m3uUrlInput = pl.url; m3uRawInput = pl.content; showSavedPlaylistsDialog = false
                                    applyParsedPlaylistOrDirect(pl.url, pl.content, pl.name)
                                    CloudflareClient.updateM3uRoomStream(context, zegoRoomId, pl.url, pl.name, pl.content.takeIf { it.isNotBlank() })
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC),
                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(pl.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), modifier = Modifier.padding(12.dp))
                            }
                        }
                    }
                    TextButton(onClick = { showSavedPlaylistsDialog = false }, modifier = Modifier.align(Alignment.End)) { Text("إغلاق", fontFamily = TajawalFontFamily) }
                }
            }
        }
    }

    if (isExitConfirmDialogOpen) {
        SharedMediaExitConfirmDialog(
            onDismiss = { isExitConfirmDialogOpen = false },
            onConfirmExit = { isExitConfirmDialogOpen = false; exitRoomCleanly() },
            isHostOrOwner = isAdmin || isHost,
            onConfirmEndAndDeleteRoom = {
                isExitConfirmDialogOpen = false
                CloudflareClient.deleteM3uRoom(context, zegoRoomId) { ok ->
                    if (ok) {
                        Toast.makeText(context, "تم حذف وإنهاء الغرفة نهائياً", Toast.LENGTH_SHORT).show()
                        exitRoomCleanly()
                    } else {
                        Toast.makeText(context, "تعذر حذف الغرفة", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (isInviteFriendsDialogOpen) {
        SharedMediaInviteFriendsDialog(
            roomId = zegoRoomId,
            roomTitle = roomTitle.ifBlank { "غرفة M3U" },
            roomCode = roomCode,
            privacyMode = RoomPrivacyMode.INVITE_ONLY,
            currentUserId = currentUserId,
            friendsForInvite = friendsForInvite,
            isLoadingInviteFriends = isLoadingInviteFriends,
            invitedFriendIds = invitedFriendIds,
            onDismiss = { isInviteFriendsDialogOpen = false },
            onInviteSucceeded = { friendId ->
                if (roomInvitedIds.none { it.equals(friendId, ignoreCase = true) }) {
                    roomInvitedIds.add(friendId)
                    RoomNavState.activeM3uInvitedIds = roomInvitedIds.toList()
                }
            }
        )
    }

    if (isFullscreenPlay) {
        val isLocalVolMuted = MediaStreamPlaybackHolder.userVolume <= 0.01f
        SharedFullscreenLandscapeShell(
            roomUsers = roomUsers,
            chatMessages = chatMessages,
            currentUserId = currentUserId,
            roomTitle = roomTitle,
            isLocalTalking = isIntercomTalking,
            isLocalCameraActive = isCameraActive,
            isFillScreen = isFullscreenFillScreen,
            onToggleFillScreen = {
                val next = !isFullscreenFillScreen
                isFullscreenFillScreen = next
                FullscreenHudPrefs.setFillScreen(context, next)
                MediaStreamPlaybackHolder.setFullscreenFill(next)
            },
            onExitFullscreen = { isFullscreenPlay = false },
            mediaContent = {
                SharedMediaStreamPlayerBox(
                    roomId = zegoRoomId,
                    playerHeight = 0.dp,
                    emptyIcon = Icons.Default.PlaylistPlay,
                    emptyTitle = "بانتظار تشغيل البث أو اختيار قناة",
                    emptySubtitle = "اختر قناة أو فيلماً للعرض بملء الشاشة",
                    loadingLabel = "جاري تحميل البث المباشر...",
                    hasPlaybackPermission = hasPlaybackPermission,
                    isWebViewMounted = isWebViewMounted,
                    isRoomDisposed = isRoomDisposed,
                    isDark = true,
                    webViewRefHolder = webViewRefHolder,
                    textureViewRefHolder = textureViewRefHolder,
                    enableSubtitles = true,
                    isFullscreen = true
                )
            },
            topBarExtraContent = { onInteract ->
                if (hasPlaybackPermission) {
                    FullscreenIconChip(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل",
                        active = isPlaying,
                        onClick = {
                            onInteract()
                            val next = !isPlaying
                            MediaStreamPlaybackHolder.setPlaybackPlaying(context, next)
                            syncSocket.broadcastPlaybackState(next, currentPositionSec)
                        }
                    )
                }
                FullscreenIconChip(
                    icon = if (isLocalVolMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    contentDescription = if (isLocalVolMuted) "تشغيل الصوت" else "كتم الصوت",
                    active = isLocalVolMuted,
                    activeColor = Color(0xFFDC2626),
                    onClick = {
                        onInteract()
                        MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
                    }
                )
                FullscreenIconChip(
                    icon = Icons.Default.Public,
                    contentDescription = "متصفح جلب البث",
                    active = showGoogleWebBrowser,
                    activeColor = Color(0xFF0891B2),
                    onClick = {
                        onInteract()
                        showGoogleWebBrowser = true
                    }
                )
                if (movieSites.isNotEmpty()) {
                    Box {
                        FullscreenIconChip(
                            icon = Icons.Default.MovieFilter,
                            contentDescription = "مواقع الأفلام",
                            active = showMovieSitesMenuFullscreen,
                            activeColor = Color(0xFF7C3AED),
                            onClick = {
                                onInteract()
                                showMovieSitesMenuFullscreen = true
                            }
                        )
                        if (movieSites.size > 1) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(2.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF22C55E))
                                    .border(1.dp, Color.White, CircleShape)
                            )
                        }
                        DropdownMenu(
                            expanded = showMovieSitesMenuFullscreen,
                            onDismissRequest = { showMovieSitesMenuFullscreen = false }
                        ) {
                            movieSites.forEach { site ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = site.name,
                                            fontFamily = TajawalFontFamily,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFFA855F7), modifier = Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        showMovieSitesMenuFullscreen = false
                                        browserLastUrl = site.url
                                        isBrowserCaptureActive = true
                                        showGoogleWebBrowser = true
                                    }
                                )
                            }
                        }
                    }
                }
            },
            mediaVolume = MediaStreamPlaybackHolder.userVolume,
            isMediaMuted = isLocalVolMuted,
            onMediaVolumeChange = { vol -> MediaStreamPlaybackHolder.applyUserVolume(vol) },
            onToggleMediaMute = {
                MediaStreamPlaybackHolder.applyUserVolume(if (isLocalVolMuted) 1.0f else 0.0f)
            },
            onToggleMic = { setTalking(!isIntercomTalking) },
            onToggleCamera = { toggleCamera() },
            onSendMessage = { msg ->
                val clean = msg.trim()
                if (clean.isNotEmpty()) {
                    chatMessages.add(YouTubeChatMessage("m3c_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(5)}", currentUserName, clean, "الآن", true))
                    syncSocket.broadcastChatMessage(clean)
                }
            },
            canSeek = hasPlaybackPermission && !MediaStreamPlaybackHolder.isLiveStream && totalDurationSec > 1.5f,
            isLiveStream = MediaStreamPlaybackHolder.isLiveStream,
            positionSec = currentPositionSec,
            durationSec = totalDurationSec,
            onSeekTo = { target ->
                val safeTarget = target.coerceIn(0f, totalDurationSec.coerceAtLeast(1f))
                MediaStreamPlaybackHolder.seekTo(safeTarget)
                syncSocket.broadcastPlaybackState(isPlaying, safeTarget)
            },
            onSwitchCamera = {
                isFrontCamera = !isFrontCamera
                if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
            },
            canManageMembers = (isHost || isAppOwner) && !isStealthMode,
            onMemberAction = { target, action ->
                val idx = roomUsers.indexOfFirst { it.id.equals(target.id, ignoreCase = true) }
                when (action) {
                    "KICK" -> roomUsers.removeAll { it.id.equals(target.id, ignoreCase = true) }
                    "SET_MODERATOR" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشرف 🛡️", canChangeVideo = true)
                    "DEMOTE" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشاهد", canChangeVideo = false)
                    "ALLOW_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = true)
                    "RESTRICT_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = false)
                    "MUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = true)
                    "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = false)
                    "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = true)
                    "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = false)
                }
                syncSocket.broadcastMemberAction(target.id, action)
            },
            searchQuery = channelSearchQuery,
            onSearchQueryChange = if (hasPlaybackPermission) ({ q -> channelSearchQuery = q }) else null,
            onSearchSubmit = if (hasPlaybackPermission) ({ q -> channelSearchQuery = q }) else null,
            searchPlaceholder = "بحث قناة أو مقطع...",
            searchResults = remember(parsedChannels.toList(), channelSearchQuery, currentStreamUrl) {
                val q = channelSearchQuery.trim()
                val filtered = if (q.isEmpty()) parsedChannels.toList() else parsedChannels.filter {
                    it.name.contains(q, true) || it.groupTitle.contains(q, true)
                }
                filtered.distinctBy { it.streamUrl }.take(35).mapIndexed { idx, ch ->
                    FullscreenSearchResultItem(
                        id = "${ch.id}_$idx",
                        title = ch.name,
                        subtitle = ch.groupTitle,
                        badge = "M3U",
                        thumbnailUrl = ch.logoUrl,
                        isCurrent = ch.streamUrl == currentStreamUrl
                    )
                }
            },
            onSelectSearchResult = { item ->
                val target = parsedChannels.firstOrNull { it.name == item.title && it.groupTitle == item.subtitle }
                    ?: parsedChannels.firstOrNull { it.name == item.title }
                if (target != null) {
                    selectChannel(target)
                }
            },
            previewThumbnailUrlProvider = { MediaStreamPlaybackHolder.currentPosterUrl },
            onGrabPreviewBitmap = { sec -> MediaStreamPlaybackHolder.grabPreviewFrameAtSec(sec) },
            availableQualities = MediaStreamPlaybackHolder.availableVideoHeights,
            selectedQuality = MediaStreamPlaybackHolder.selectedQualityHeight,
            onSelectQuality = { h -> MediaStreamPlaybackHolder.selectVideoQuality(h) }
        )
    }

    if (showSubtitleStudio) {
        M3uSubtitleStudioDialog(
            roomTitle = roomTitle,
            currentStreamUrl = currentStreamUrl,
            currentMediaTitle = MediaStreamPlaybackHolder.currentMediaTitle,
            videoDurationSec = totalDurationSec,
            isLiveStream = MediaStreamPlaybackHolder.isLiveStream,
            hasPlaybackPermission = hasPlaybackPermission,
            isDark = isDark,
            onBroadcastSubtitleToRoom = { url, label, lang, offsetMs, timeScale, enabled, isEmbeddedHls ->
                syncSocket.broadcastSubtitleState(url, label, lang, offsetMs, timeScale, enabled, isEmbeddedHls)
            },
            onDismiss = { showSubtitleStudio = false }
        )
    }

    if (showGoogleWebBrowser) {
        M3uWebBrowserSnifferDialog(
            initialUrl = browserLastUrl,
            isCaptureActive = isBrowserCaptureActive,
            capturedStreams = browserCapturedStreams,
            rejectedUrls = browserRejectedUrls,
            movieSites = movieSites.toList(),
            isDark = isDark,
            onToggleCapture = { isBrowserCaptureActive = it },
            onUrlChanged = { rawUrl ->
                val unwrapped = unwrapWebProxyTargetUrl(rawUrl)
                val fmt = detectCapturedMediaFormat(unwrapped)
                if (
                    unwrapped.startsWith("http", ignoreCase = true) &&
                    !unwrapped.equals("about:blank", ignoreCase = true) &&
                    !(isDirectPlayableVideoFormat(fmt) && !isLikelyHlsSegmentChunk(unwrapped))
                ) {
                    browserLastUrl = unwrapped
                }
            },
            onStreamCaptured = { item ->
                val idx = browserCapturedStreams.indexOfFirst { it.url == item.url }
                if (idx >= 0) {
                    browserCapturedStreams[idx] = item
                } else {
                    browserCapturedStreams.add(0, item)
                }
            },
            onRejectStream = { url ->
                if (!browserRejectedUrls.contains(url)) {
                    browserRejectedUrls.add(url)
                }
            },
            onConfirmConvertToPlayer = { item ->
                applyCapturedStreamToRoomPlayer(item)
            },
            onClearCaptured = {
                browserCapturedStreams.clear()
                browserRejectedUrls.clear()
            },
            onDismiss = { showGoogleWebBrowser = false }
        )
    }
}

private data class M3uCapturedStreamItem(
    val url: String,
    val formatLabel: String,
    val title: String,
    val resolutionLabel: String = "",
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val durationSec: Long? = null,
    val isLive: Boolean = false,
    val hasAudio: Boolean? = null,
    val hasVideo: Boolean? = null,
    val probeCompleted: Boolean = false,
    val capturedAt: Long = System.currentTimeMillis(),
    val referer: String = "",
    val origin: String = "",
    val userAgent: String = "",
    val localCookie: String = "",
    val requiredVlessNodeId: String = ""
)

private val m3uProbeHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

private const val M3U_SNIFFER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

private fun formatCapturedResolution(width: Int, height: Int): String {
    if (width <= 0 && height <= 0) return ""
    return when {
        height >= 2160 || width >= 3840 -> "4K (2160p)"
        height >= 1440 || width >= 2560 -> "1440p"
        height >= 1080 || width >= 1920 -> "1080p"
        height >= 720 || width >= 1280 -> "720p"
        height >= 480 || width >= 854 -> "480p"
        height >= 360 || width >= 640 -> "360p"
        height > 0 && width > 0 -> "${width}x${height}"
        height > 0 -> "${height}p"
        else -> "${width}px"
    }
}

private fun formatCapturedDuration(durationSec: Long?, isLive: Boolean): String {
    if (isLive) return "بث مباشر"
    if (durationSec == null || durationSec <= 0L) return "غير محدد"
    val h = durationSec / 3600L
    val m = (durationSec % 3600L) / 60L
    val s = durationSec % 60L
    return if (h > 0L) String.format("%02d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

private fun copyCapturedStreamUrl(context: Context, url: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("رابط الفيديو", url))
        Toast.makeText(context, "تم نسخ الرابط", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {}
}

private fun isLikelyAudioOnlyUrl(url: String): Boolean {
    val lower = url.trim().lowercase()
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    val lastSeg = pathOnly.substringAfterLast('/')
    if (pathOnly.endsWith(".m4a") ||
        pathOnly.endsWith(".aac") ||
        pathOnly.endsWith(".mp3") ||
        pathOnly.endsWith(".opus") ||
        pathOnly.endsWith(".ogg") ||
        pathOnly.endsWith(".flac") ||
        pathOnly.endsWith(".wav")
    ) {
        return true
    }
    if (lower.contains("audio_only") ||
        lower.contains("audio-only") ||
        lower.contains("mime=audio") ||
        lower.contains("mime=audio%2f") ||
        lower.contains("type=audio") ||
        lower.contains("only_audio=1") ||
        lower.contains("itag=139") ||
        lower.contains("itag=140") ||
        lower.contains("itag=141") ||
        lower.contains("itag=249") ||
        lower.contains("itag=250") ||
        lower.contains("itag=251")
    ) {
        return true
    }
    if (pathOnly.contains("/audio/") ||
        pathOnly.contains("/sound/") ||
        pathOnly.contains("_audio") ||
        pathOnly.contains("-audio") ||
        Regex("""(^|[-_/])a\d{1,2}\.m3u8$""").containsMatchIn(lastSeg) ||
        Regex("""(^|[-_/])audio[-_a-z0-9]*\.m3u8$""").containsMatchIn(lastSeg) ||
        Regex("""^index-a\d+.*\.m3u8$""").containsMatchIn(lastSeg) ||
        Regex("""^tracks-a\d+.*\.m3u8$""").containsMatchIn(lastSeg)
    ) {
        return true
    }
    return false
}

private fun buildSiblingMasterPlaylistCandidates(streamUrl: String): List<String> {
    if (!streamUrl.contains(".m3u8", ignoreCase = true)) return emptyList()
    return runCatching {
        val clean = streamUrl.substringBefore('#')
        val query = clean.substringAfter('?', "")
        val pathPart = clean.substringBefore('?')
        val lastSlash = pathPart.lastIndexOf('/')
        if (lastSlash <= 8) return emptyList()
        val baseDir = pathPart.substring(0, lastSlash + 1)
        val qSuffix = if (query.isNotBlank()) "?$query" else ""
        listOf("master.m3u8", "playlist.m3u8", "index.m3u8")
            .map { "$baseDir$it$qSuffix" }
            .filter { !it.equals(clean, ignoreCase = true) }
    }.getOrDefault(emptyList())
}

private fun isCapturedAudioAndVideoValid(item: M3uCapturedStreamItem): Boolean {
    if (isLikelyAudioOnlyUrl(item.url)) return false
    if (item.hasVideo == false || item.hasAudio == false) return false
    return true
}

private fun resolveRelativeHlsUrl(baseUrl: String, line: String): String {
    val clean = line.trim()
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
        return clean
    }
    return try {
        java.net.URI(baseUrl).resolve(clean).toString()
    } catch (_: Throwable) {
        clean
    }
}

private fun probeMediaWithRetriever(
    targetUrl: String,
    headers: Map<String, String>
): M3uCapturedStreamItem? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(targetUrl, headers)
        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val hasVidMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
        val hasAudMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        val hasVid = if (hasVidMeta != null) hasVidMeta.equals("yes", ignoreCase = true) else if (w > 0 || h > 0) true else null
        val hasAud = if (hasAudMeta != null) hasAudMeta.equals("yes", ignoreCase = true) else null
        val resLabel = formatCapturedResolution(w, h)
        val durSec = if (durMs != null && durMs > 0L) durMs / 1000L else null
        M3uCapturedStreamItem(
            url = targetUrl,
            formatLabel = "",
            title = "",
            resolutionLabel = resLabel,
            widthPx = w,
            heightPx = h,
            durationSec = durSec,
            isLive = false,
            hasAudio = hasAud,
            hasVideo = hasVid,
            probeCompleted = true
        )
    } catch (_: Throwable) {
        null
    } finally {
        try { retriever.release() } catch (_: Throwable) {}
    }
}

private suspend fun probeCapturedStreamMetadata(
    item: M3uCapturedStreamItem,
    pageReferer: String,
    cookieHeader: String
): M3uCapturedStreamItem = withContext(Dispatchers.IO) {
    val headers = buildMap {
        put("User-Agent", M3U_SNIFFER_USER_AGENT)
        if (pageReferer.isNotBlank()) put("Referer", pageReferer)
        if (cookieHeader.isNotBlank()) put("Cookie", cookieHeader)
    }
    if (item.formatLabel == "M3U8") {
        val probedHls = withTimeoutOrNull(7500L) {
            try {
                fun fetchText(u: String): String {
                    val reqBuilder = Request.Builder().url(u).header("User-Agent", M3U_SNIFFER_USER_AGENT)
                    if (pageReferer.isNotBlank()) reqBuilder.header("Referer", pageReferer)
                    if (cookieHeader.isNotBlank()) reqBuilder.header("Cookie", cookieHeader)
                    val probeClient = VlessWsProxyEngine.getActiveVlessProbeClient() ?: m3uProbeHttpClient
                    return probeClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) "" else (resp.body?.string()?.take(524288).orEmpty())
                    }
                }

                val rootText = fetchText(item.url)
                if (rootText.isBlank()) return@withTimeoutOrNull null

                var bestW = 0
                var bestH = 0
                var bestVariantUrl = ""
                var bestBandwidth = -1L
                var detectedAudio: Boolean? = null
                var detectedVideo: Boolean? = null

                val audioGroupIds = mutableSetOf<String>()
                var hasAnyAudioMediaTag = false
                if (rootText.contains("#EXT-X-MEDIA:", ignoreCase = true) &&
                    rootText.contains("TYPE=AUDIO", ignoreCase = true)
                ) {
                    hasAnyAudioMediaTag = true
                    val linesForMedia = rootText.lines()
                    for (rawLn in linesForMedia) {
                        val ln = rawLn.trim()
                        if (ln.startsWith("#EXT-X-MEDIA:", ignoreCase = true) && ln.contains("TYPE=AUDIO", ignoreCase = true)) {
                            Regex("""GROUP-ID="([^"]*)"""", RegexOption.IGNORE_CASE)
                                .find(ln)?.groupValues?.getOrNull(1)?.trim()
                                ?.takeIf { it.isNotBlank() }
                                ?.let { audioGroupIds.add(it) }
                        }
                    }
                }

                val lines = rootText.lines().map { it.trim() }
                if (rootText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                    var bestVariantScore = -1L
                    for (i in lines.indices) {
                        val ln = lines[i]
                        if (ln.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                            val resMatch = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(ln)
                            val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                            val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                            val bw = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE).find(ln)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                            val codecs = Regex("""CODECS="([^"]*)"""", RegexOption.IGNORE_CASE).find(ln)?.groupValues?.getOrNull(1).orEmpty().lowercase()
                            val audioGroupRef = Regex("""AUDIO="([^"]*)"""", RegexOption.IGNORE_CASE).find(ln)?.groupValues?.getOrNull(1).orEmpty().trim()
                            val hasLinkedAudio = audioGroupRef.isNotBlank() && (audioGroupIds.isEmpty() || audioGroupIds.contains(audioGroupRef))
                            val cHasAudio = codecs.contains("mp4a") || codecs.contains("aac") || codecs.contains("ac-3") || codecs.contains("ec-3") || codecs.contains("opus") || codecs.contains("mp3")
                            val cHasVideo = codecs.contains("avc1") || codecs.contains("hvc1") || codecs.contains("hev1") || codecs.contains("vp9") || codecs.contains("vp09") || codecs.contains("av01") || w > 0 || h > 0

                            val variantHasVideo: Boolean? = when {
                                cHasVideo || w > 0 || h > 0 -> true
                                codecs.isNotBlank() && cHasAudio && !cHasVideo -> false
                                else -> null
                            }
                            val variantHasAudio: Boolean? = when {
                                cHasAudio || hasLinkedAudio || hasAnyAudioMediaTag -> true
                                codecs.isNotBlank() && cHasVideo && !cHasAudio && !hasLinkedAudio -> false
                                else -> null
                            }

                            var nextUrl = ""
                            for (j in (i + 1) until lines.size) {
                                val cand = lines[j]
                                if (cand.isNotEmpty() && !cand.startsWith("#")) {
                                    nextUrl = resolveRelativeHlsUrl(item.url, cand)
                                    break
                                }
                            }
                            val isMuxedAV = (variantHasVideo == true && variantHasAudio == true)
                            val score = (if (isMuxedAV) 1_000_000_000L else if (variantHasVideo == true) 100_000_000L else 0L) +
                                (h.toLong() * 100_000L) + (bw / 1000L).coerceAtMost(99_999L)
                            if (score > bestVariantScore) {
                                bestVariantScore = score
                                if (w > 0) bestW = w
                                if (h > 0) bestH = h
                                bestBandwidth = bw
                                detectedVideo = variantHasVideo
                                detectedAudio = variantHasAudio
                                if (nextUrl.isNotBlank()) bestVariantUrl = nextUrl
                            }
                        }
                    }
                }

                val mediaText = if (bestVariantUrl.isNotBlank() && bestVariantUrl != item.url) {
                    fetchText(bestVariantUrl).ifBlank { rootText }
                } else {
                    rootText
                }
                val mediaBaseUrl = if (bestVariantUrl.isNotBlank()) bestVariantUrl else item.url
                var extInfTotal = 0.0
                var firstSegmentUrl = ""
                val mediaLines = mediaText.lines().map { it.trim() }
                for (ln in mediaLines) {
                    if (ln.startsWith("#EXTINF:", ignoreCase = true)) {
                        val secVal = ln.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull()
                        if (secVal != null && secVal > 0.0) extInfTotal += secVal
                    } else if (ln.isNotEmpty() && !ln.startsWith("#") && firstSegmentUrl.isBlank()) {
                        firstSegmentUrl = resolveRelativeHlsUrl(mediaBaseUrl, ln)
                    }
                }

                // Detect audio-only media playlists strictly by segment extension/path
                if (firstSegmentUrl.isNotBlank()) {
                    val segLower = firstSegmentUrl.lowercase().substringBefore('?').substringBefore('#')
                    if (segLower.endsWith(".aac") || segLower.endsWith(".m4a") || segLower.endsWith(".mp3") || segLower.endsWith(".opus") || segLower.endsWith(".ogg")) {
                        detectedVideo = false
                        detectedAudio = true
                    }
                }
                if (isLikelyAudioOnlyUrl(mediaBaseUrl) || isLikelyAudioOnlyUrl(item.url)) {
                    detectedVideo = false
                    detectedAudio = true
                }

                val hasEndList = mediaText.contains("#EXT-X-ENDLIST", ignoreCase = true) ||
                    mediaText.contains("#EXT-X-PLAYLIST-TYPE:VOD", ignoreCase = true)
                val isLive = !hasEndList && extInfTotal < 120.0
                val durSec = if (!isLive && extInfTotal >= 1.0) extInfTotal.toLong() else null

                if ((bestW == 0 && bestH == 0) || detectedAudio == null || detectedVideo == null) {
                    val segTarget = if (firstSegmentUrl.isNotBlank() && !firstSegmentUrl.endsWith(".m3u8", true)) firstSegmentUrl else ""
                    if (segTarget.isNotBlank()) {
                        val segMeta = withTimeoutOrNull(3500L) { probeMediaWithRetriever(segTarget, headers) }
                        if (segMeta != null) {
                            if (bestW == 0 && segMeta.widthPx > 0) bestW = segMeta.widthPx
                            if (bestH == 0 && segMeta.heightPx > 0) bestH = segMeta.heightPx
                            if (detectedAudio == null && segMeta.hasAudio != null) detectedAudio = segMeta.hasAudio
                            if (detectedVideo == null && segMeta.hasVideo != null) detectedVideo = segMeta.hasVideo
                        }
                    }
                }

                item.copy(
                    resolutionLabel = formatCapturedResolution(bestW, bestH),
                    widthPx = bestW,
                    heightPx = bestH,
                    durationSec = durSec,
                    isLive = isLive,
                    hasAudio = detectedAudio,
                    hasVideo = detectedVideo,
                    probeCompleted = true
                )
            } catch (_: Throwable) {
                null
            }
        }
        return@withContext probedHls ?: item.copy(probeCompleted = true)
    }

    val probedDirect = withTimeoutOrNull(6500L) {
        probeMediaWithRetriever(item.url, headers)
    }
    if (probedDirect != null) {
        return@withContext item.copy(
            resolutionLabel = probedDirect.resolutionLabel,
            widthPx = probedDirect.widthPx,
            heightPx = probedDirect.heightPx,
            durationSec = probedDirect.durationSec,
            isLive = false,
            hasAudio = probedDirect.hasAudio,
            hasVideo = probedDirect.hasVideo,
            probeCompleted = true
        )
    }
    item.copy(probeCompleted = true)
}

private fun extractTitleFromUrlSlug(pageUrl: String): String {
    return runCatching {
        val path = Uri.parse(pageUrl).path.orEmpty().trim('/')
        if (path.isBlank()) return@runCatching ""
        val ignored = setOf("watch", "movie", "movies", "film", "films", "video", "embed", "player", "stream", "ar", "en", "play", "v")
        val segments = path.split('/').map { it.trim() }.filter { it.isNotBlank() }
        val candidate = segments.reversed().firstOrNull { seg ->
            val low = seg.lowercase()
            low !in ignored && low.length >= 3 && !low.all { it.isDigit() }
        }.orEmpty()
        if (candidate.isBlank()) return@runCatching ""
        Uri.decode(candidate)
            .replace(Regex("\\.(html?|php|aspx?|mp4|m3u8|mkv)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[-_+]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(72)
    }.getOrDefault("")
}

private fun cleanExtractedMovieTitle(rawTitle: String, pageUrl: String): String {
    val noisePatterns = listOf(
        Regex("مشاهدة\\s+(فيلم|فلم|مسلسل|انمي|أنمي|حلقة)", RegexOption.IGNORE_CASE),
        Regex("اون\\s*لاين|أون\\s*لاين|online|watch\\s+free|free\\s+streaming", RegexOption.IGNORE_CASE),
        Regex("مترجم(ة)?|مدبلج(ة)?|كامل(ة)?|بجودة\\s*عالية", RegexOption.IGNORE_CASE),
        Regex("\\b(1080p|720p|480p|4k|uhd|web-dl|webrip|bluray|hdrip|hdtv|hd)\\b", RegexOption.IGNORE_CASE)
    )
    var candidate = rawTitle.trim()
    if (candidate.contains('|')) candidate = candidate.substringBefore('|').trim()
    if (candidate.contains(" - ")) candidate = candidate.substringBefore(" - ").trim()
    if (candidate.contains(" – ")) candidate = candidate.substringBefore(" – ").trim()
    noisePatterns.forEach { rx -> candidate = candidate.replace(rx, " ") }
    candidate = candidate.replace(Regex("\\s+"), " ").trim(' ', '-', '_', '|', ':')
    val lower = candidate.lowercase()
    val generic = candidate.length < 2 || lower in setOf("google", "home", "player", "video", "embed", "loading", "index")
    if (generic) {
        val slug = extractTitleFromUrlSlug(pageUrl)
        if (slug.isNotBlank()) return slug
    }
    return candidate.take(64)
}

private class M3uWebSnifferJsBridge(
    private val onUrlFound: (String, Boolean) -> Unit,
    private val onVideoTapGestureCb: (String, Boolean) -> Unit = { _, _ -> },
    private val onVideoTappedCb: (String, String, String) -> Unit = { _, _, _ -> },
    private val onSpaRouteChangedCb: (String) -> Unit = {},
    private val onSubtitleFoundCb: (String, String, String) -> Unit = { _, _, _ -> },
    private val onPageMetadataCb: (String, String) -> Unit = { _, _ -> }
) {
    @JavascriptInterface
    fun onMediaFound(rawUrl: String?) {
        onMediaFound(rawUrl, false)
    }

    @JavascriptInterface
    fun onMediaFound(rawUrl: String?, isHistoryResource: Boolean) {
        val u = rawUrl?.trim().orEmpty()
        if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) {
            onUrlFound(u, isHistoryResource)
        }
    }

    @JavascriptInterface
    fun onSubtitleFound(rawUrl: String?, label: String?, lang: String?) {
        val u = rawUrl?.trim().orEmpty()
        if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) {
            onSubtitleFoundCb(u, label?.trim().orEmpty(), lang?.trim().orEmpty())
        }
    }

    @JavascriptInterface
    fun onPageMetadata(smartTitle: String?, pageUrl: String?) {
        val t = smartTitle?.trim().orEmpty()
        val p = pageUrl?.trim().orEmpty()
        if (t.isNotBlank() || p.isNotBlank()) {
            onPageMetadataCb(t, p)
        }
    }

    @JavascriptInterface
    fun onVideoTapGesture() {
        onVideoTapGestureCb("", false)
    }

    @JavascriptInterface
    fun onVideoTapGesture(pageUrl: String?) {
        onVideoTapGestureCb(pageUrl?.trim().orEmpty(), false)
    }

    @JavascriptInterface
    fun onVideoTapGesture(pageUrl: String?, hasVisibleBlobVideo: Boolean) {
        onVideoTapGestureCb(pageUrl?.trim().orEmpty(), hasVisibleBlobVideo)
    }

    @JavascriptInterface
    fun onVideoElementTapped(rawUrl: String?, pageTitle: String?) {
        onVideoElementTapped(rawUrl, pageTitle, "")
    }

    @JavascriptInterface
    fun onVideoElementTapped(rawUrl: String?, pageTitle: String?, pageUrl: String?) {
        val u = rawUrl?.trim().orEmpty()
        val title = pageTitle?.trim().orEmpty()
        val pg = pageUrl?.trim().orEmpty()
        if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) {
            onVideoTappedCb(u, title, pg)
        } else {
            onVideoTapGestureCb(pg, false)
        }
    }

    @JavascriptInterface
    fun onSpaRouteChanged(newPageUrl: String?) {
        val u = newPageUrl?.trim().orEmpty()
        if (u.isNotBlank()) onSpaRouteChangedCb(u)
    }
}

private fun detectCapturedMediaFormat(url: String): String? {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val lower = trimmed.lowercase()
    if (lower.contains("google-analytics.com") ||
        lower.contains("doubleclick.net") ||
        lower.contains("googlesyndication.com") ||
        lower.contains("googletagmanager.com")
    ) {
        return null
    }
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    if (pathOnly.endsWith(".js") || pathOnly.endsWith(".mjs") || pathOnly.endsWith(".css") ||
        pathOnly.endsWith(".png") || pathOnly.endsWith(".jpg") || pathOnly.endsWith(".jpeg") ||
        pathOnly.endsWith(".gif") || pathOnly.endsWith(".webp") || pathOnly.endsWith(".svg") ||
        pathOnly.endsWith(".woff") || pathOnly.endsWith(".woff2") || pathOnly.endsWith(".ttf") ||
        pathOnly.endsWith(".ico")
    ) {
        return null
    }
    if (isLikelyAudioOnlyUrl(lower)) {
        return null
    }
    return when {
        pathOnly.endsWith(".m3u8") || lower.contains(".m3u8?") || lower.contains(".m3u8&") || lower.contains("format=m3u8") || lower.contains("output=hls") -> "M3U8"
        pathOnly.endsWith(".mp4") || lower.contains(".mp4?") || lower.contains(".mp4&") || lower.contains("mime=video/mp4") || lower.contains("mime=video%2fmp4") -> "MP4"
        pathOnly.endsWith(".mkv") || lower.contains(".mkv?") -> "MKV"
        pathOnly.endsWith(".webm") || lower.contains(".webm?") -> "WEBM"
        pathOnly.endsWith(".mov") || lower.contains(".mov?") -> "MOV"
        pathOnly.endsWith(".ts") || lower.contains(".ts?") || lower.contains(".ts&") || lower.contains("output=mpegts") -> "TS"
        else -> null
    }
}

private fun isDirectPlayableVideoFormat(fmt: String?): Boolean {
    return fmt == "M3U8" || fmt == "MP4" || fmt == "MKV" || fmt == "WEBM" || fmt == "MOV"
}

private fun isLikelyHlsSegmentChunk(url: String): Boolean {
    val pathLast = url.trim().lowercase().substringBefore('?').substringBefore('#').substringAfterLast('/')
    if (!pathLast.endsWith(".ts")) return false
    return pathLast.startsWith("seg") ||
        pathLast.startsWith("chunk") ||
        pathLast.startsWith("frag") ||
        pathLast.startsWith("part") ||
        pathLast.startsWith("media_") ||
        Regex(""".*[-_]\d{2,}\.ts$""").matches(pathLast) ||
        Regex("""^\d+\.ts$""").matches(pathLast)
}

private fun stripCfwrQueryParam(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (!trimmed.contains("ref=cfwr", ignoreCase = true)) return trimmed
    return runCatching {
        val uri = Uri.parse(trimmed)
        val names = uri.queryParameterNames
        if (names.none { it.equals("ref", ignoreCase = true) && uri.getQueryParameter(it).equals("cfwr", ignoreCase = true) }) {
            return trimmed
        }
        val builder = uri.buildUpon().clearQuery()
        for (name in names) {
            val values = uri.getQueryParameters(name)
            for (v in values) {
                if (name.equals("ref", ignoreCase = true) && v.equals("cfwr", ignoreCase = true)) continue
                builder.appendQueryParameter(name, v)
            }
        }
        builder.build().toString()
    }.getOrDefault(trimmed)
}

private fun unwrapWebProxyTargetUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return ""
    val lower = trimmed.lowercase()
    if (lower.contains("/api/web-proxy?") || lower.contains("/proxy?")) {
        val inner = runCatching { Uri.parse(trimmed).getQueryParameter("url") }.getOrNull()
        if (!inner.isNullOrBlank() && (inner.startsWith("http://", true) || inner.startsWith("https://", true))) {
            return stripCfwrQueryParam(inner)
        }
    }
    return stripCfwrQueryParam(trimmed)
}

private fun resolveBrowserInputToUrl(rawInput: String): String {
    val q = rawInput.trim()
    if (q.isEmpty()) return "https://www.google.com"
    if (q.startsWith("http://", ignoreCase = true) || q.startsWith("https://", ignoreCase = true)) {
        return stripCfwrQueryParam(q)
    }
    if (!q.contains(" ") && q.contains(".") && !q.startsWith(".")) {
        return "https://$q"
    }
    return "https://www.google.com/search?q=${Uri.encode(q)}"
}

private fun shouldBypassWebProxyForHost(rawUrl: String): Boolean {
    val host = runCatching { Uri.parse(rawUrl).host?.lowercase().orEmpty() }.getOrDefault("")
    if (host.isBlank()) return true
    if (
        host == "google.com" ||
        host.endsWith(".google.com") ||
        Regex("""^(www\.)?google\.[a-z.]{2,}$""").matches(host) ||
        host == "gstatic.com" ||
        host.endsWith(".gstatic.com") ||
        host == "googleapis.com" ||
        host.endsWith(".googleapis.com") ||
        host == "googleusercontent.com" ||
        host.endsWith(".googleusercontent.com") ||
        host == "googlevideo.com" ||
        host.endsWith(".googlevideo.com") ||
        host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtu.be" ||
        host.endsWith(".ytimg.com")
    ) {
        return true
    }
    return false
}

private fun resolveWebNavigationUrl(rawUrl: String, depth: Int = 0): String? {
    if (depth > 3) return null
    val u = stripCfwrQueryParam(rawUrl.trim())
    if (
        u.isEmpty() ||
        u.startsWith("javascript:", ignoreCase = true) ||
        u.startsWith("about:blank", ignoreCase = true) ||
        u.startsWith("data:", ignoreCase = true) ||
        u.startsWith("blob:", ignoreCase = true)
    ) {
        return null
    }
    if (u.startsWith("intent://", ignoreCase = true)) {
        val fallbackMatch = Regex(""";S\.browser_fallback_url=([^;]+)""").find(u)
        if (fallbackMatch != null) {
            val decoded = Uri.decode(fallbackMatch.groupValues[1])
            val resolvedFallback = resolveWebNavigationUrl(decoded, depth + 1)
            if (resolvedFallback != null) return resolvedFallback
        }
        val schemeMatch = Regex(""";scheme=([a-zA-Z0-9+.-]+)""").find(u)
        val scheme = schemeMatch?.groupValues?.getOrNull(1)?.lowercase()?.takeIf { it == "http" || it == "https" } ?: "https"
        val stripped = "$scheme://" + u.substring("intent://".length).substringBefore("#Intent;")
        return resolveWebNavigationUrl(stripped, depth + 1)
    }
    if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val parsed = runCatching { Uri.parse(u) }.getOrNull() ?: return u
    val host = parsed.host?.lowercase().orEmpty()
    val path = parsed.path?.lowercase().orEmpty()
    if ((host == "google.com" || host.endsWith(".google.com") || host.startsWith("www.google.")) && path == "/url") {
        val candidate = parsed.getQueryParameter("q")
            ?: parsed.getQueryParameter("url")
            ?: parsed.getQueryParameter("u")
        if (!candidate.isNullOrBlank()) {
            val unwrapped = resolveWebNavigationUrl(candidate, depth + 1)
            if (unwrapped != null) return unwrapped
        }
    }
    return stripCfwrQueryParam(u)
}

private val M3U_BROWSER_SNIFFER_JS = """
(function() {
  try {
    function toAbsUrl(u) {
      if (!u || typeof u !== 'string') return '';
      var trimmed = u.trim();
      if (!trimmed || trimmed.indexOf('blob:') === 0 || trimmed.indexOf('data:') === 0) return '';
      try {
        return new URL(trimmed, window.location.href).href;
      } catch (e) {
        return '';
      }
    }
    function reportUrl(u, isHistory) {
      var abs = toAbsUrl(u);
      if (!abs) return;
      try {
        if (window.AlmahalaSniffer && typeof window.AlmahalaSniffer.onMediaFound === 'function') {
          window.AlmahalaSniffer.onMediaFound(abs, !!isHistory);
        }
      } catch (e) {}
    }
    function isPlayableDirectHref(u) {
      if (!u) return false;
      var l = u.toLowerCase().split('#')[0].split('?')[0];
      return l.endsWith('.m3u8') || l.endsWith('.mp4') || l.endsWith('.mkv') || l.endsWith('.webm') || l.endsWith('.mov') || u.toLowerCase().indexOf('.m3u8?') !== -1 || u.toLowerCase().indexOf('.mp4?') !== -1;
    }
    function isElementTrulyVisible(el) {
      if (!el || !el.getBoundingClientRect) return false;
      try {
        var r = el.getBoundingClientRect();
        var vw = window.innerWidth || document.documentElement.clientWidth || 0;
        var vh = window.innerHeight || document.documentElement.clientHeight || 0;
        if (r.width < 24 || r.height < 24) return false;
        if (r.bottom <= 0 || r.right <= 0 || r.top >= vh || r.left >= vw) return false;
        var st = window.getComputedStyle(el);
        if (!st || st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0.05) return false;
        return true;
      } catch (e) {
        return false;
      }
    }
    function getVisibleRectArea(el) {
      try {
        var r = el.getBoundingClientRect();
        var vw = window.innerWidth || document.documentElement.clientWidth || 0;
        var vh = window.innerHeight || document.documentElement.clientHeight || 0;
        var w = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0));
        var h = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
        return w * h;
      } catch (e) {
        return 0;
      }
    }
    function pointInRect(el, x, y) {
      if (typeof x !== 'number' || typeof y !== 'number' || (x === 0 && y === 0)) return false;
      try {
        var r = el.getBoundingClientRect();
        return x >= r.left - 8 && x <= r.right + 8 && y >= r.top - 8 && y <= r.bottom + 8;
      } catch (e) {
        return false;
      }
    }
    function extractSrcFromVideoEl(v) {
      if (!v) return '';
      var cand = v.currentSrc || v.src || (v.getAttribute && (v.getAttribute('src') || v.getAttribute('data-src')));
      if (cand && cand.indexOf('blob:') !== 0) return toAbsUrl(cand);
      if (v.querySelectorAll) {
        var sources = v.querySelectorAll('source');
        for (var i = 0; i < sources.length; i++) {
          var s = sources[i].src || (sources[i].getAttribute && sources[i].getAttribute('src'));
          if (s && s.indexOf('blob:') !== 0) return toAbsUrl(s);
        }
      }
      return '';
    }
    function findVisibleVideoUrlAtPoint(target, tapX, tapY) {
      if (!target) return '';
      if (target.tagName === 'VIDEO' && isElementTrulyVisible(target)) {
        return extractSrcFromVideoEl(target);
      }
      var anchor = target.closest ? target.closest('a[href]') : null;
      if (anchor && isElementTrulyVisible(anchor) && anchor.href && isPlayableDirectHref(anchor.href)) {
        return toAbsUrl(anchor.href);
      }
      if (document.elementsFromPoint && typeof tapX === 'number' && typeof tapY === 'number') {
        try {
          var stack = document.elementsFromPoint(tapX, tapY) || [];
          for (var si = 0; si < stack.length; si++) {
            var hit = stack[si];
            if (hit && hit.tagName === 'VIDEO' && isElementTrulyVisible(hit)) {
              var hs = extractSrcFromVideoEl(hit);
              if (hs) return hs;
            }
            if (hit && hit.tagName === 'A' && hit.href && isPlayableDirectHref(hit.href) && isElementTrulyVisible(hit)) {
              return toAbsUrl(hit.href);
            }
          }
        } catch (e) {}
      }
      var container = target.closest ? target.closest('video, .video-js, .jwplayer, .plyr, .artplayer-video-player, .dplayer, [class*="player"], [id*="player"], [class*="video"], [data-video], [data-src]') : null;
      if (container && isElementTrulyVisible(container)) {
        if (container.tagName === 'VIDEO') {
          return extractSrcFromVideoEl(container);
        }
        var dataSrc = container.getAttribute && (container.getAttribute('data-src') || container.getAttribute('data-video') || container.getAttribute('data-file'));
        if (dataSrc && isPlayableDirectHref(dataSrc)) return toAbsUrl(dataSrc);
        var innerVideos = container.querySelectorAll ? container.querySelectorAll('video') : [];
        for (var iv = 0; iv < innerVideos.length; iv++) {
          if (isElementTrulyVisible(innerVideos[iv])) {
            var innerSrc = extractSrcFromVideoEl(innerVideos[iv]);
            if (innerSrc) return innerSrc;
          }
        }
      }
      var allVideos = document.querySelectorAll('video');
      var bestVideo = null;
      var bestScore = -1;
      for (var k = 0; k < allVideos.length; k++) {
        var vidEl = allVideos[k];
        if (!isElementTrulyVisible(vidEl)) continue;
        var vSrc = extractSrcFromVideoEl(vidEl);
        if (!vSrc || !isPlayableDirectHref(vSrc)) continue;
        var score = getVisibleRectArea(vidEl);
        if (pointInRect(vidEl, tapX, tapY)) score += 2000000;
        if (!vidEl.paused && vidEl.currentTime > 0) score += 150000;
        if (score > bestScore) {
          bestScore = score;
          bestVideo = vSrc;
        }
      }
      return bestVideo || '';
    }
    function reportSubtitle(u, label, lang) {
      var abs = toAbsUrl(u);
      if (!abs) return;
      try {
        if (window.AlmahalaSniffer && typeof window.AlmahalaSniffer.onSubtitleFound === 'function') {
          window.AlmahalaSniffer.onSubtitleFound(abs, label || '', lang || '');
        } else {
          reportUrl(abs, false);
        }
      } catch (e) {}
    }
    function extractSmartPageTitle() {
      try {
        var og = document.querySelector('meta[property="og:title"], meta[name="og:title"]');
        if (og && og.content && og.content.trim().length > 2) return og.content.trim();
        var tw = document.querySelector('meta[name="twitter:title"], meta[property="twitter:title"]');
        if (tw && tw.content && tw.content.trim().length > 2) return tw.content.trim();
        var ldNodes = document.querySelectorAll('script[type="application/ld+json"]');
        for (var li = 0; li < ldNodes.length; li++) {
          var rawLd = (ldNodes[li].textContent || '').trim();
          if (!rawLd) continue;
          try {
            var parsed = JSON.parse(rawLd);
            var arr = Array.isArray(parsed) ? parsed : [parsed];
            for (var ai = 0; ai < arr.length; ai++) {
              var obj = arr[ai];
              if (obj && (obj['@type'] === 'Movie' || obj['@type'] === 'VideoObject' || obj['@type'] === 'TVEpisode' || obj['@type'] === 'TVSeries') && obj.name) {
                return String(obj.name).trim();
              }
            }
          } catch (e) {}
        }
        var h1 = document.querySelector('h1');
        if (h1 && h1.innerText && h1.innerText.trim().length > 2) return h1.innerText.trim();
      } catch (e) {}
      return (document.title || '').trim();
    }
    function reportPageMeta() {
      try {
        var bestTitle = extractSmartPageTitle();
        if (window.AlmahalaSniffer && typeof window.AlmahalaSniffer.onPageMetadata === 'function') {
          window.AlmahalaSniffer.onPageMetadata(bestTitle || '', window.location.href || '');
        }
      } catch (e) {}
    }
    function scanSubtitles() {
      try {
        var tracks = document.querySelectorAll('track[src]');
        for (var ti = 0; ti < tracks.length; ti++) {
          var tr = tracks[ti];
          var kind = (tr.getAttribute('kind') || 'subtitles').toLowerCase();
          if (kind === 'subtitles' || kind === 'captions' || kind === '') {
            var tSrc = tr.getAttribute('src') || tr.src || '';
            var tLabel = tr.getAttribute('label') || '';
            var tLang = tr.getAttribute('srclang') || '';
            if (tSrc) reportSubtitle(tSrc, tLabel, tLang);
          }
        }
        var links = document.querySelectorAll('a[href]');
        for (var ai = 0; ai < links.length; ai++) {
          var href = links[ai].getAttribute('href') || '';
          var lowH = href.toLowerCase().split('?')[0].split('#')[0];
          if (lowH.endsWith('.vtt') || lowH.endsWith('.srt') || lowH.endsWith('.ass') || lowH.endsWith('.ssa')) {
            reportSubtitle(href, (links[ai].innerText || '').trim().slice(0, 40), '');
          }
        }
        var subRegex = new RegExp('https?:[^"\\x27\\s<>]+\\.(?:vtt|srt|ass|ssa)(?:\\?[^"\\x27\\s<>]*)?', 'gi');
        var scripts = document.querySelectorAll('script:not([src])');
        for (var si = 0; si < scripts.length; si++) {
          var txt = scripts[si].textContent || '';
          if (txt.length > 200000 || (txt.indexOf('.vtt') === -1 && txt.indexOf('.srt') === -1 && txt.indexOf('.ass') === -1)) continue;
          var matches = txt.match(subRegex);
          if (matches) {
            for (var mi = 0; mi < Math.min(matches.length, 12); mi++) {
              var foundSub = matches[mi].replace(/\\\//g, '/');
              var ctxLow = foundSub.toLowerCase();
              var langGuess = (ctxLow.indexOf('arab') !== -1 || ctxLow.indexOf('_ar') !== -1 || ctxLow.indexOf('.ar.') !== -1 || ctxLow.indexOf('/ar/') !== -1) ? 'ar' : '';
              reportSubtitle(foundSub, langGuess === 'ar' ? 'العربية' : '', langGuess);
            }
          }
        }
      } catch (e) {}
    }
    function scanDom() {
      try {
        var vids = document.querySelectorAll('video, source');
        for (var i = 0; i < vids.length; i++) {
          var el = vids[i];
          var hostVid = el.tagName === 'VIDEO' ? el : (el.closest ? el.closest('video') : null);
          if (hostVid && !isElementTrulyVisible(hostVid)) continue;
          if (el.currentSrc) reportUrl(el.currentSrc, false);
          if (el.src) reportUrl(el.src, false);
          var attrSrc = el.getAttribute && el.getAttribute('src');
          if (attrSrc) reportUrl(attrSrc, false);
        }
        scanSubtitles();
        reportPageMeta();
        if (window.performance && performance.getEntriesByType) {
          var res = performance.getEntriesByType('resource') || [];
          for (var j = 0; j < res.length; j++) {
            if (res[j] && res[j].name) reportUrl(res[j].name, true);
          }
        }
      } catch (e) {}
    }
    function notifyRouteIfChanged() {
      var curHref = window.location.href || '';
      if (window.__almahalaPageHref !== curHref) {
        window.__almahalaPageHref = curHref;
        window.__almahalaLastTapMs = 0;
        window.__almahalaLastTappedEl = null;
        try {
          if (window.AlmahalaSniffer && typeof window.AlmahalaSniffer.onSpaRouteChanged === 'function') {
            window.AlmahalaSniffer.onSpaRouteChanged(curHref);
          }
        } catch (e) {}
      }
    }
    if (!window.__almahalaSnifferInstalled) {
      window.__almahalaSnifferInstalled = true;
      window.__almahalaPageHref = window.location.href || '';
      window.__almahalaLastTapMs = 0;
      window.__almahalaLastTappedEl = null;
      var origPush = history.pushState;
      if (typeof origPush === 'function') {
        history.pushState = function() {
          var r = origPush.apply(this, arguments);
          notifyRouteIfChanged();
          return r;
        };
      }
      var origReplace = history.replaceState;
      if (typeof origReplace === 'function') {
        history.replaceState = function() {
          var r = origReplace.apply(this, arguments);
          notifyRouteIfChanged();
          return r;
        };
      }
      window.addEventListener('popstate', notifyRouteIfChanged, true);
      window.addEventListener('hashchange', notifyRouteIfChanged, true);

      var origFetch = window.fetch;
      if (typeof origFetch === 'function') {
        window.fetch = function(input) {
          try {
            var u = typeof input === 'string' ? input : (input && input.url);
            if (u) reportUrl(u, false);
          } catch (e) {}
          return origFetch.apply(this, arguments);
        };
      }
      var origOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function(method, url) {
        try { if (url) reportUrl(url, false); } catch (e) {}
        return origOpen.apply(this, arguments);
      };
      document.addEventListener('click', function(ev) {
        try {
          notifyRouteIfChanged();
          var t = ev && ev.target;
          if (!t) return;
          var inVideoArea = (t.tagName === 'VIDEO') || (t.closest && t.closest('video, .video-js, .jwplayer, .plyr, .artplayer-video-player, .dplayer, [class*="player"], [id*="player"], [class*="video"], [class*="play-btn"], [class*="play_btn"], [aria-label*="Play"], [data-video], [data-src]'));
          var directAnchor = t.closest ? t.closest('a[href]') : null;
          var directHref = (directAnchor && isElementTrulyVisible(directAnchor) && directAnchor.href && isPlayableDirectHref(directAnchor.href)) ? toAbsUrl(directAnchor.href) : '';
          if (inVideoArea || directHref) {
            window.__almahalaLastTapMs = Date.now();
            window.__almahalaLastTappedEl = t;
            var tapX = (typeof ev.clientX === 'number') ? ev.clientX : -1;
            var tapY = (typeof ev.clientY === 'number') ? ev.clientY : -1;
            var foundSrc = directHref || findVisibleVideoUrlAtPoint(t, tapX, tapY);
            var hasVisibleBlob = false;
            if (!foundSrc) {
              var allV = document.querySelectorAll('video');
              for (var bi = 0; bi < allV.length; bi++) {
                if (!isElementTrulyVisible(allV[bi])) continue;
                var curS = allV[bi].currentSrc || allV[bi].src || '';
                if (curS.indexOf('blob:') === 0 || allV[bi].readyState > 0) {
                  hasVisibleBlob = true;
                  break;
                }
              }
            }
            if (window.AlmahalaSniffer) {
              if (foundSrc && typeof window.AlmahalaSniffer.onVideoElementTapped === 'function') {
                window.AlmahalaSniffer.onVideoElementTapped(foundSrc, document.title || '', window.location.href || '');
              } else if (typeof window.AlmahalaSniffer.onVideoTapGesture === 'function') {
                window.AlmahalaSniffer.onVideoTapGesture(window.location.href || '', hasVisibleBlob);
              }
            }
          }
        } catch (e) {}
      }, true);
      document.addEventListener('play', function(ev) {
        try {
          var v = ev && ev.target;
          if (!v || v.tagName !== 'VIDEO') return;
          if (!isElementTrulyVisible(v)) return;
          var src = extractSrcFromVideoEl(v);
          if (src) reportUrl(src, false);
          if ((Date.now() - (window.__almahalaLastTapMs || 0)) <= 4500 && src && window.AlmahalaSniffer && typeof window.AlmahalaSniffer.onVideoElementTapped === 'function') {
            window.AlmahalaSniffer.onVideoElementTapped(src, document.title || '', window.location.href || '');
          }
        } catch (e) {}
      }, true);
    }
    notifyRouteIfChanged();
    scanDom();
  } catch (e) {}
})();
""".trimIndent()

private const val M3U_PREFS_NAME = "almahala_m3u_browser_prefs"
private const val KEY_EXTERNAL_VPS_PROXY_URL = "external_vps_proxy_url"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun M3uWebBrowserSnifferDialog(
    initialUrl: String,
    isCaptureActive: Boolean,
    capturedStreams: List<M3uCapturedStreamItem>,
    rejectedUrls: List<String>,
    movieSites: List<CloudflareClient.MovieSiteItem> = emptyList(),
    isDark: Boolean,
    onToggleCapture: (Boolean) -> Unit,
    onUrlChanged: (String) -> Unit,
    onStreamCaptured: (M3uCapturedStreamItem) -> Unit,
    onRejectStream: (String) -> Unit,
    onConfirmConvertToPlayer: (M3uCapturedStreamItem) -> Unit,
    onClearCaptured: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val focusManager = LocalFocusManager.current
    val urlFocusRequester = remember { FocusRequester() }
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputBg = if (isDark) DarkBg else Color(0xFFF1F5F9)
    val borderColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
    val primaryBlue = if (isDark) DarkPrimaryBlue else Color(0xFF2563EB)
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    val initialSafeUrl = remember(initialUrl) {
        unwrapWebProxyTargetUrl(initialUrl).takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: "https://www.google.com"
    }
    var addressText by remember { mutableStateOf(initialSafeUrl) }
    var isUrlEditing by remember { mutableStateOf(false) }
    var currentPageTitle by remember { mutableStateOf("Google") }
    var smartPageTitle by remember { mutableStateOf("") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showCapturedDrawer by remember { mutableStateOf(false) }
    var showBrowserSitesMenu by remember { mutableStateOf(false) }
    var pendingPlayerTransfer by remember { mutableStateOf<M3uCapturedStreamItem?>(null) }
    var onlyOver10Min by remember { mutableStateOf(true) }
    val probingUrls = remember { mutableStateListOf<String>() }
    var lastDiscoveryAtMs by remember { mutableLongStateOf(0L) }

    val webViewRef = remember { AtomicReference<WebView?>(null) }
    var webViewRecreateNonce by remember { mutableIntStateOf(0) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }
    var customFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val prefs = remember { context.getSharedPreferences(M3U_PREFS_NAME, Context.MODE_PRIVATE) }
    var isProxyEnabled by remember {
        mutableStateOf(GlobalV2RayManager.isGlobalActive() || prefs.getBoolean("m3u_browser_proxy_enabled", false))
    }
    val proxyEnabledRef = remember { AtomicBoolean(isProxyEnabled) }
    LaunchedEffect(isProxyEnabled) {
        proxyEnabledRef.set(isProxyEnabled)
        prefs.edit().putBoolean("m3u_browser_proxy_enabled", isProxyEnabled).apply()
    }
    var customVpsProxyUrl by remember {
        mutableStateOf(prefs.getString(KEY_EXTERNAL_VPS_PROXY_URL, "").orEmpty().trim().trimEnd('/'))
    }
    val customVpsProxyUrlRef = remember { AtomicReference(customVpsProxyUrl) }
    LaunchedEffect(customVpsProxyUrl) {
        customVpsProxyUrlRef.set(customVpsProxyUrl.trim().trimEnd('/'))
    }
    var showVpsConfigDialog by remember { mutableStateOf(false) }
    var vpsInputText by remember(showVpsConfigDialog) { mutableStateOf(customVpsProxyUrl) }

    val workerBaseUrl = remember { CloudflareClient.getBaseUrl(context).trimEnd('/') }
    val cfBlockedHosts = remember { ConcurrentHashMap.newKeySet<String>() }
    val lastUserVideoTapAtMs = remember { AtomicLong(0L) }
    val directLaunchLock = remember { AtomicBoolean(false) }
    val currentPageGeneration = remember { AtomicInteger(0) }
    val stalePreviousPageUrls = remember { ConcurrentHashMap.newKeySet<String>() }
    val currentPageDetectedUrls = remember { ConcurrentHashMap.newKeySet<String>() }
    val preTapUrlsSnapshot = remember { ConcurrentHashMap.newKeySet<String>() }
    val currentPageLatestPlayableUrl = remember { AtomicReference("") }
    val lastNavigatedUrlRef = remember { AtomicReference("") }

    var activeAdminProxy by remember { mutableStateOf<CloudflareClient.RemoteBrowserProxyConfig?>(null) }
    val activeAdminProxyRef = remember { AtomicReference<CloudflareClient.RemoteBrowserProxyConfig?>(null) }
    LaunchedEffect(activeAdminProxy) {
        activeAdminProxyRef.set(activeAdminProxy)
    }

    var isProxyChecking by remember { mutableStateOf(false) }
    var proxyVerifiedOk by remember { mutableStateOf<Boolean?>(null) }
    var vlessNodes by remember { mutableStateOf<List<CloudflareClient.RemoteBrowserProxyConfig>>(emptyList()) }
    var isVlessLoading by remember { mutableStateOf(false) }
    var showV2RaySheet by remember { mutableStateOf(false) }
    var testingVlessNodeId by remember { mutableStateOf<String?>(null) }
    var vlessNodeTestResults by remember { mutableStateOf<Map<String, Pair<Boolean, String>>>(emptyMap()) }
    val tunnelProxyFailureCount = remember { AtomicInteger(0) }
    val tunnelProxyTrippedUntilMs = remember { AtomicLong(0L) }
    val tunnelFallbackNotified = remember { AtomicBoolean(false) }
    val vlessProxyOverrideActiveRef = remember { AtomicBoolean(false) }
    val isDisposedRef = remember { AtomicBoolean(false) }
    val vlessStartJobRef = remember { AtomicReference<Job?>(null) }
    val vlessLoopbackSupported = remember {
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) }.getOrDefault(false)
    }

    fun applyWebViewVlessProxyOverride(
        cfg: CloudflareClient.RemoteBrowserProxyConfig,
        onApplied: ((Boolean) -> Unit)? = null
    ) {
        if (!VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
            onApplied?.invoke(false)
            return
        }
        vlessStartJobRef.getAndSet(null)?.cancel()
        VlessWsProxyEngine.init(context)
        VlessWsProxyEngine.setActiveVlessNode(cfg)
        GlobalV2RayManager.cacheNode(context, cfg)
        if (isDisposedRef.get()) {
            onApplied?.invoke(false)
            return
        }
        // Ultra-fast warm start (< 100ms): starts IPv4 loopback + ProxyController immediately
        // without slow redundant blocking probes. Learned host strategies load from SharedPreferences.
        val job = coroutineScope.launch(Dispatchers.Main) {
            if (isDisposedRef.get()) return@launch
            GlobalV2RayManager.startFast(
                context = context,
                cfg = cfg,
                keepActiveForGlobal = GlobalV2RayManager.isGlobalActive()
            ) { started ->
                if (isDisposedRef.get()) {
                    if (!GlobalV2RayManager.isGlobalActive()) {
                        GlobalV2RayManager.releaseAfterM3uExit(context)
                    }
                    return@startFast
                }
                vlessProxyOverrideActiveRef.set(started && vlessLoopbackSupported)
                onApplied?.invoke(started)
            }
        }
        vlessStartJobRef.set(job)
    }

    fun clearWebViewVlessProxyOverride(
        stopLoopback: Boolean = true,
        clearActiveNode: Boolean = true,
        forceStopEvenIfGlobal: Boolean = false,
        onCleared: (() -> Unit)? = null
    ) {
        vlessStartJobRef.getAndSet(null)?.cancel()
        if (!forceStopEvenIfGlobal && GlobalV2RayManager.isGlobalActive()) {
            // Keep Global V2Ray Mode alive seamlessly across the rest of the app
            onCleared?.invoke()
            return
        }
        vlessProxyOverrideActiveRef.set(false)
        if (stopLoopback) {
            GlobalV2RayManager.stopCompletely(context, clearActiveNode = clearActiveNode, onDone = onCleared)
            return
        } else if (clearActiveNode) {
            VlessWsProxyEngine.setActiveVlessNode(null)
        }
        onCleared?.invoke()
    }

    fun loadAdminProxyFromServer(onResult: ((Boolean, CloudflareClient.RemoteBrowserProxyConfig?) -> Unit)? = null) {
        CloudflareClient.fetchActiveBrowserProxy(context) { ok, cfg ->
            if (ok) {
                activeAdminProxy = cfg
                activeAdminProxyRef.set(cfg)
            }
            onResult?.invoke(ok, if (ok) cfg else activeAdminProxyRef.get())
        }
    }

    fun loadVlessNodesFromServer(onResult: ((Boolean, List<CloudflareClient.RemoteBrowserProxyConfig>, String, String?) -> Unit)? = null) {
        isVlessLoading = true
        CloudflareClient.fetchVlessNodes(context) { ok, list, activeId, err ->
            isVlessLoading = false
            if (ok) {
                vlessNodes = list
            }
            onResult?.invoke(ok, if (ok) list else vlessNodes, activeId, err)
        }
    }

    LaunchedEffect(Unit) {
        VlessWsProxyEngine.init(context)
        // Instant warm restore from cached node if enabled (no waiting for network!)
        val cachedNode = GlobalV2RayManager.getCachedActiveNode()
        if ((isProxyEnabled || GlobalV2RayManager.isGlobalActive()) && cachedNode != null && VlessWsProxyEngine.isVlessWsTlsSupported(cachedNode)) {
            activeAdminProxy = cachedNode
            activeAdminProxyRef.set(cachedNode)
            isProxyEnabled = true
            proxyEnabledRef.set(true)
            applyWebViewVlessProxyOverride(cachedNode) { ok ->
                proxyVerifiedOk = ok
            }
        }
        loadAdminProxyFromServer { _, cfg ->
            if ((isProxyEnabled || GlobalV2RayManager.isGlobalActive()) && cfg != null) {
                tunnelProxyFailureCount.set(0)
                tunnelProxyTrippedUntilMs.set(0L)
                tunnelFallbackNotified.set(false)
                if (cfg.type == "vless" && VlessWsProxyEngine.isVlessWsTlsSupported(cfg)) {
                    GlobalV2RayManager.cacheNode(context, cfg)
                    val alreadySame = LocalVlessHttpProxy.isRunning() && LocalVlessHttpProxy.getActiveNodeId() == cfg.id
                    if (!alreadySame) {
                        applyWebViewVlessProxyOverride(cfg) { usedNativeProxy ->
                            proxyVerifiedOk = usedNativeProxy || VlessWsProxyEngine.getActiveVlessNode() != null
                            webViewRef.get()?.reload()
                        }
                    } else {
                        proxyVerifiedOk = true
                    }
                } else {
                    proxyVerifiedOk = true
                    clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true) {
                        webViewRef.get()?.reload()
                    }
                }
            } else if (isProxyEnabled && cfg == null && !GlobalV2RayManager.isGlobalActive()) {
                proxyVerifiedOk = false
                clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true)
            }
        }
        loadVlessNodesFromServer()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                runCatching {
                    webViewRef.get()?.apply {
                        onResume()
                        resumeTimers()
                        visibility = View.VISIBLE
                        invalidate()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val directHttpClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
    val noRedirectDirectHttpClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
    val tunnelClientCache = remember { ConcurrentHashMap<String, Pair<OkHttpClient, OkHttpClient>>() }

    fun getTunnelClientsForProxy(cfg: CloudflareClient.RemoteBrowserProxyConfig): Pair<OkHttpClient, OkHttpClient> {
        val key = "${cfg.type}|${cfg.host}|${cfg.port}|${cfg.username}|${cfg.password}|${cfg.uuid}|${cfg.sni}|${cfg.wsHost}|${cfg.wsPath}|${cfg.security}|${cfg.network}"
        return tunnelClientCache.getOrPut(key) {
            val builder = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .protocols(listOf(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(true)

            when (cfg.type) {
                "vless" -> {
                    val vlessFactory = VlessWsProxyEngine.createVlessWsSocketFactory(cfg)
                    // Pass-through synthetic address preserves target hostname for remote DNS resolution inside VLESS
                    val remoteDns = VlessWsProxyEngine.createRemoteDns()
                    builder.proxy(Proxy.NO_PROXY)
                        .dns(remoteDns)
                        .socketFactory(vlessFactory)
                }
                "socks5" -> {
                    val socksFactory = createSocks5hSocketFactory(
                        proxyHost = cfg.host,
                        proxyPort = cfg.port,
                        username = cfg.username,
                        password = cfg.password
                    )
                    // Pass-through synthetic address preserves target hostname with zero local DNS lookup
                    val remoteDns = object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> =
                            listOf(InetAddress.getByAddress(hostname, byteArrayOf(10, 0, 0, 1)))
                    }
                    builder.proxy(Proxy.NO_PROXY)
                        .dns(remoteDns)
                        .socketFactory(socksFactory)
                }
                else -> {
                    val javaProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(cfg.host, cfg.port))
                    builder.proxy(javaProxy)
                    if (cfg.username.isNotBlank()) {
                        builder.proxyAuthenticator { _, response ->
                            if (response.request.header("Proxy-Authorization") != null) {
                                null
                            } else {
                                val cred = Credentials.basic(cfg.username, cfg.password)
                                response.request.newBuilder().header("Proxy-Authorization", cred).build()
                            }
                        }
                    }
                }
            }
            val redirectClient = builder.followRedirects(true).followSslRedirects(true).build()
            val noRedirectClient = builder.followRedirects(false).followSslRedirects(false).build()
            redirectClient to noRedirectClient
        }
    }

    fun probeActiveProxyConnectivity(
        cfg: CloudflareClient.RemoteBrowserProxyConfig,
        onDone: (Boolean, Long, String, String) -> Unit
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            var winningType = cfg.type
            fun trySingleConfig(candidate: CloudflareClient.RemoteBrowserProxyConfig): Pair<Boolean, String> {
                return try {
                    if (candidate.type == "vless") {
                        val (vOk, _, vMsg) = VlessWsProxyEngine.probeVlessWsEndToEnd(candidate)
                        vOk to vMsg
                    } else if (candidate.type == "vps") {
                        val vpsBase = candidate.vpsUrl.trim().trimEnd('/')
                        if (vpsBase.isBlank()) {
                            false to "رابط VPS غير مضبوط"
                        } else {
                            val req = Request.Builder()
                                .url("$vpsBase/proxy?url=${Uri.encode("https://www.google.com/generate_204")}&raw=1")
                                .get()
                                .build()
                            val probeClient = directHttpClient.newBuilder()
                                .connectTimeout(5, TimeUnit.SECONDS)
                                .readTimeout(7, TimeUnit.SECONDS)
                                .callTimeout(9, TimeUnit.SECONDS)
                                .build()
                            probeClient.newCall(req).execute().use { r ->
                                if (r.code == 204 || r.code in 200..399) {
                                    true to "متصل"
                                } else {
                                    false to "خادم VPS أعاد رمز ${r.code}"
                                }
                            }
                        }
                    } else {
                        val (redirClient, _) = getTunnelClientsForProxy(candidate)
                        val probeClient = redirClient.newBuilder()
                            .connectTimeout(5, TimeUnit.SECONDS)
                            .readTimeout(6, TimeUnit.SECONDS)
                            .callTimeout(8, TimeUnit.SECONDS)
                            .build()
                        val req = Request.Builder()
                            .url("https://www.google.com/generate_204")
                            .header("User-Agent", "Mozilla/5.0")
                            .get()
                            .build()
                        probeClient.newCall(req).execute().use { r ->
                            if (r.code == 204 || r.code in 200..399) {
                                true to "متصل"
                            } else {
                                false to "رمز الاستجابة ${r.code}"
                            }
                        }
                    }
                } catch (e: Throwable) {
                    false to (e.message?.take(60) ?: "انتهت مهلة الاتصال")
                }
            }

            var result = trySingleConfig(cfg)
            if (!result.first && (cfg.type == "socks5" || cfg.type == "http")) {
                val altType = if (cfg.type == "socks5") "http" else "socks5"
                val altAttempt = trySingleConfig(cfg.copy(type = altType))
                if (altAttempt.first) {
                    winningType = altType
                    result = altAttempt
                }
            }
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            withContext(Dispatchers.Main) {
                onDone(result.first, elapsed, result.second, winningType)
            }
        }
    }

    val captureActiveState by rememberUpdatedState(isCaptureActive)
    val pageTitleState by rememberUpdatedState(currentPageTitle)
    val pageUrlState by rememberUpdatedState(addressText)
    val capturedRef by rememberUpdatedState(capturedStreams)

    fun resetPageMediaGeneration(newUrl: String = "") {
        val cleanPageUrl = stripCfwrQueryParam(newUrl.trim())
        val prevUrl = lastNavigatedUrlRef.get()
        if (cleanPageUrl.isNotBlank() && cleanPageUrl == prevUrl) {
            return
        }
        if (cleanPageUrl.isNotBlank()) {
            lastNavigatedUrlRef.set(cleanPageUrl)
        }
        currentPageGeneration.incrementAndGet()
        lastUserVideoTapAtMs.set(0L)
        directLaunchLock.set(false)
        stalePreviousPageUrls.addAll(currentPageDetectedUrls)
        currentPageDetectedUrls.clear()
        preTapUrlsSnapshot.clear()
        currentPageLatestPlayableUrl.set("")
        smartPageTitle = ""
    }

    fun isAudioAndVideoValid(s: M3uCapturedStreamItem): Boolean {
        return isCapturedAudioAndVideoValid(s)
    }

    fun isDurationAcceptable(s: M3uCapturedStreamItem): Boolean {
        if (!onlyOver10Min) return true
        if (s.isLive) return true
        val dur = s.durationSec ?: return true
        return dur >= 600L
    }

    val eligibleDisplayStreams = remember(capturedStreams.toList(), onlyOver10Min) {
        capturedStreams
            .filter { isAudioAndVideoValid(it) && isDurationAcceptable(it) }
            .sortedWith(
                compareByDescending<M3uCapturedStreamItem> { (it.hasVideo == true && it.hasAudio == true) }
                    .thenByDescending { (it.durationSec ?: 0L) >= 600L || it.isLive }
                    .thenByDescending { it.heightPx }
                    .thenByDescending { it.durationSec ?: 0L }
            )
    }
    val skippedShortCount = remember(capturedStreams.toList()) {
        capturedStreams.count { isAudioAndVideoValid(it) && !it.isLive && it.durationSec != null && it.durationSec > 0L && it.durationSec < 600L }
    }

    fun launchDirectStreamToPlayer(rawUrl: String, explicitTitle: String = "") {
        val cleanUrl = unwrapWebProxyTargetUrl(rawUrl)
        val initialFmt = detectCapturedMediaFormat(cleanUrl)
        val bestRawTitle = smartPageTitle.ifBlank { explicitTitle }.ifBlank { pageTitleState }
        val title = cleanExtractedMovieTitle(bestRawTitle, pageUrlState)
            .ifBlank { "فيديو ${initialFmt ?: "مباشر"}" }
            .take(64)

        // Build prioritized list of candidate URLs: prefer current page master M3U8 / muxed streams, never audio-only
        val candidateUrls = LinkedHashSet<String>()
        if (initialFmt != null && isDirectPlayableVideoFormat(initialFmt) && !isLikelyHlsSegmentChunk(cleanUrl) && !isLikelyAudioOnlyUrl(cleanUrl)) {
            candidateUrls.add(cleanUrl)
        }
        val otherPageUrls = currentPageDetectedUrls
            .filter { u ->
                !stalePreviousPageUrls.contains(u) &&
                    !rejectedUrls.contains(u) &&
                    !isLikelyAudioOnlyUrl(u) &&
                    isDirectPlayableVideoFormat(detectCapturedMediaFormat(u)) &&
                    !isLikelyHlsSegmentChunk(u)
            }
            .sortedByDescending { u ->
                val lower = u.lowercase()
                when {
                    lower.contains("master.m3u8") || lower.contains("playlist.m3u8") -> 100
                    detectCapturedMediaFormat(u) == "M3U8" -> 80
                    detectCapturedMediaFormat(u) == "MP4" -> 60
                    else -> 40
                }
            }
        candidateUrls.addAll(otherPageUrls)
        // If an HLS variant or audio-only playlist was hit, also check sibling master/playlist URLs in the same directory
        if (cleanUrl.contains(".m3u8", ignoreCase = true)) {
            candidateUrls.addAll(buildSiblingMasterPlaylistCandidates(cleanUrl))
        }
        if (candidateUrls.isEmpty()) {
            if (isLikelyAudioOnlyUrl(cleanUrl)) {
                Toast.makeText(context, "تم تجاهل رابط صوت فقط — جاري انتظار رابط فيديو وصوت معاً", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!directLaunchLock.compareAndSet(false, true)) return
        val refUrl = pageUrlState
        val genAtStart = currentPageGeneration.get()
        Toast.makeText(context, "جاري التحقق من رابط فيديو وصوت معاً...", Toast.LENGTH_SHORT).show()

        coroutineScope.launch {
            var verifiedMuxedItem: M3uCapturedStreamItem? = null
            var bestFallbackItem: M3uCapturedStreamItem? = null
            var sawAudioOnlyOrVideoOnly = false
            try {
                for (candUrl in candidateUrls.take(6)) {
                    if (currentPageGeneration.get() != genAtStart) break
                    val candFmt = detectCapturedMediaFormat(candUrl) ?: continue
                    if (!isDirectPlayableVideoFormat(candFmt) || isLikelyHlsSegmentChunk(candUrl) || isLikelyAudioOnlyUrl(candUrl)) continue
                    val cookieStr = runCatching { CookieManager.getInstance().getCookie(candUrl).orEmpty() }.getOrDefault("")
                    val existing = capturedRef.firstOrNull { it.url == candUrl && it.probeCompleted }
                    val probed = if (existing != null && existing.hasVideo != null && existing.hasAudio != null) {
                        existing
                    } else {
                        withTimeoutOrNull(4800L) {
                            probeCapturedStreamMetadata(
                                M3uCapturedStreamItem(url = candUrl, formatLabel = candFmt, title = title),
                                refUrl,
                                cookieStr
                            )
                        } ?: M3uCapturedStreamItem(url = candUrl, formatLabel = candFmt, title = title, probeCompleted = false)
                    }

                    onStreamCaptured(probed)
                    if (probed.hasVideo == false || probed.hasAudio == false) {
                        sawAudioOnlyOrVideoOnly = true
                        onRejectStream(candUrl)
                        continue
                    }
                    if (probed.hasVideo == true && probed.hasAudio == true) {
                        verifiedMuxedItem = probed
                        break
                    }
                    if (bestFallbackItem == null && probed.hasVideo != false && probed.hasAudio != false && candFmt == "M3U8") {
                        bestFallbackItem = probed
                    }
                }

                val finalItem = verifiedMuxedItem ?: if (!sawAudioOnlyOrVideoOnly) bestFallbackItem else null
                if (finalItem == null) {
                    Toast.makeText(
                        context,
                        "لم يتم العثور على رابط يجمع الصوت والصورة معاً بعد (تم تجاهل الروابط الصوتية)",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                lastUserVideoTapAtMs.set(0L)
                val resolvedTitle = cleanExtractedMovieTitle(
                    smartPageTitle.ifBlank { finalItem.title }.ifBlank { pageTitleState },
                    pageUrlState
                ).ifBlank { finalItem.title }
                val activeVlessIdNow = VlessWsProxyEngine.getActiveVlessNode()?.id.orEmpty()
                val pageCookieStr = runCatching {
                    val ck1 = CookieManager.getInstance().getCookie(finalItem.url).orEmpty()
                    val ck2 = CookieManager.getInstance().getCookie(refUrl).orEmpty()
                    when {
                        ck1.isNotBlank() -> ck1
                        else -> ck2
                    }
                }.getOrDefault("")
                pendingPlayerTransfer = finalItem.copy(
                    title = resolvedTitle,
                    referer = finalItem.referer.ifBlank { refUrl },
                    origin = finalItem.origin.ifBlank { VlessWsProxyEngine.resolveOriginFromUrl(refUrl) },
                    userAgent = finalItem.userAgent.ifBlank { M3U_SNIFFER_USER_AGENT },
                    localCookie = finalItem.localCookie.ifBlank { pageCookieStr },
                    requiredVlessNodeId = finalItem.requiredVlessNodeId.ifBlank { activeVlessIdNow }
                )
            } finally {
                mainHandler.postDelayed({ directLaunchLock.set(false) }, 1200L)
            }
        }
    }

    fun handleDetectedUrl(rawUrl: String, fromHistoryPerf: Boolean = false, explicitFromVisibleTap: Boolean = false) {
        val cleanUrl = unwrapWebProxyTargetUrl(rawUrl)
        val lowerClean = cleanUrl.lowercase().substringBefore('?').substringBefore('#')
        if (lowerClean.endsWith(".srt") || lowerClean.endsWith(".vtt") || lowerClean.endsWith(".ass") || lowerClean.endsWith(".ssa")) {
            M3uSubtitleManager.registerBrowserSubtitleCandidate(cleanUrl)
            return
        }
        val format = detectCapturedMediaFormat(cleanUrl) ?: return

        if (explicitFromVisibleTap) {
            stalePreviousPageUrls.remove(cleanUrl)
            currentPageDetectedUrls.add(cleanUrl)
            launchDirectStreamToPlayer(cleanUrl, pageTitleState)
            return
        }

        if (fromHistoryPerf && stalePreviousPageUrls.contains(cleanUrl) && !currentPageDetectedUrls.contains(cleanUrl)) {
            return
        }

        if (!fromHistoryPerf) {
            val tappedRecently = (System.currentTimeMillis() - lastUserVideoTapAtMs.get()) <= 3800L
            val isStaleFromPreviousPage = stalePreviousPageUrls.contains(cleanUrl) && !currentPageDetectedUrls.contains(cleanUrl)
            val seenBeforeTap = preTapUrlsSnapshot.contains(cleanUrl)
            currentPageDetectedUrls.add(cleanUrl)
            if (isDirectPlayableVideoFormat(format) && !isLikelyHlsSegmentChunk(cleanUrl) && !isStaleFromPreviousPage) {
                val existingBest = currentPageLatestPlayableUrl.get()
                if (existingBest.isBlank() || format == "M3U8" || detectCapturedMediaFormat(existingBest) != "M3U8") {
                    currentPageLatestPlayableUrl.set(cleanUrl)
                }
            }
            if (tappedRecently && !isStaleFromPreviousPage && !seenBeforeTap && isDirectPlayableVideoFormat(format) && !isLikelyHlsSegmentChunk(cleanUrl)) {
                launchDirectStreamToPlayer(cleanUrl, pageTitleState)
                return
            }
        }

        if (!captureActiveState) return
        val hostLower = runCatching { Uri.parse(cleanUrl).host.orEmpty().lowercase() }.getOrDefault("")
        if (format == "TS" && isLikelyHlsSegmentChunk(cleanUrl)) {
            val hasM3u8OnSameHost = capturedRef.any {
                it.formatLabel == "M3U8" &&
                    (hostLower.isEmpty() || it.url.contains(hostLower, ignoreCase = true))
            }
            if (hasM3u8OnSameHost) return
        }

        if (capturedRef.any { it.url == cleanUrl }) return

        val refUrlNow = pageUrlState
        val ckNow = runCatching {
            CookieManager.getInstance().getCookie(cleanUrl).orEmpty()
                .ifBlank { CookieManager.getInstance().getCookie(refUrlNow).orEmpty() }
        }.getOrDefault("")
        val initialItem = M3uCapturedStreamItem(
            url = cleanUrl,
            formatLabel = format,
            title = pageTitleState.ifBlank { "فيديو $format" }.take(64),
            referer = refUrlNow,
            origin = VlessWsProxyEngine.resolveOriginFromUrl(refUrlNow),
            userAgent = M3U_SNIFFER_USER_AGENT,
            localCookie = ckNow,
            requiredVlessNodeId = VlessWsProxyEngine.getActiveVlessNode()?.id.orEmpty()
        )
        lastDiscoveryAtMs = System.currentTimeMillis()
        onStreamCaptured(initialItem)

        if (!probingUrls.contains(cleanUrl)) {
            probingUrls.add(cleanUrl)
            val refUrl = pageUrlState
            val cookieStr = runCatching { CookieManager.getInstance().getCookie(cleanUrl).orEmpty() }.getOrDefault("")
            coroutineScope.launch {
                try {
                    val probed = probeCapturedStreamMetadata(initialItem, refUrl, cookieStr)
                    onStreamCaptured(probed)
                    if (!isAudioAndVideoValid(probed) && !rejectedUrls.contains(cleanUrl)) {
                        onRejectStream(cleanUrl)
                    }
                } finally {
                    probingUrls.remove(cleanUrl)
                }
            }
        }
    }

    fun navigateToInput() {
        val target = resolveBrowserInputToUrl(addressText)
        addressText = target
        isUrlEditing = false
        focusManager.clearFocus(force = true)
        resetPageMediaGeneration(target)
        onUrlChanged(target)
        webViewRef.get()?.loadUrl(target)
    }

    fun goHomeGoogle() {
        val home = "https://www.google.com"
        addressText = home
        isUrlEditing = false
        focusManager.clearFocus(force = true)
        resetPageMediaGeneration(home)
        onUrlChanged(home)
        webViewRef.get()?.loadUrl(home)
    }

    fun navigateToSiteUrl(targetUrl: String) {
        val clean = targetUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) return
        addressText = clean
        isUrlEditing = false
        focusManager.clearFocus(force = true)
        resetPageMediaGeneration(clean)
        onUrlChanged(clean)
        webViewRef.get()?.loadUrl(clean)
    }

    fun toggleProxyShield() {
        val next = !isProxyEnabled
        if (next) {
            cfBlockedHosts.clear()
            tunnelProxyFailureCount.set(0)
            tunnelProxyTrippedUntilMs.set(0L)
            tunnelFallbackNotified.set(false)
            isProxyEnabled = true
            proxyEnabledRef.set(true)
            isProxyChecking = true
            proxyVerifiedOk = null
            loadAdminProxyFromServer { fetchOk, cfg ->
                val localVps = customVpsProxyUrlRef.get().trim()
                if (cfg != null && (cfg.type == "socks5" || cfg.type == "http" || cfg.type == "https" || cfg.type == "vps" || cfg.type == "vless")) {
                    probeActiveProxyConnectivity(cfg) { ok, ms, detail, winType ->
                        isProxyChecking = false
                        if (ok) {
                            val effectiveCfg = if (winType != cfg.type) cfg.copy(type = winType) else cfg
                            activeAdminProxy = effectiveCfg
                            activeAdminProxyRef.set(effectiveCfg)
                            tunnelProxyFailureCount.set(0)
                            tunnelProxyTrippedUntilMs.set(0L)
                            proxyVerifiedOk = true
                            val labelTxt = if (effectiveCfg.type == "vless") {
                                "توراي فعّال ($ms ms)"
                            } else {
                                "البروكسي فعّال ($ms ms)"
                            }
                            Toast.makeText(context, labelTxt, Toast.LENGTH_SHORT).show()
                            if (effectiveCfg.type == "vless" && VlessWsProxyEngine.isVlessWsTlsSupported(effectiveCfg)) {
                                applyWebViewVlessProxyOverride(effectiveCfg) {
                                    runCatching { webViewRef.get()?.clearCache(false) }
                                    webViewRef.get()?.reload()
                                }
                            } else {
                                clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true) {
                                    runCatching { webViewRef.get()?.clearCache(false) }
                                    webViewRef.get()?.reload()
                                }
                            }
                        } else {
                            proxyVerifiedOk = false
                            tunnelProxyTrippedUntilMs.set(System.currentTimeMillis() + 30_000L)
                            tunnelFallbackNotified.set(true)
                            clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true)
                            Toast.makeText(
                                context,
                                "تعذر الاتصال بالخادم المشفّر — تم التحويل التلقائي مؤقتاً",
                                Toast.LENGTH_LONG
                            ).show()
                            runCatching { webViewRef.get()?.clearCache(false) }
                            webViewRef.get()?.reload()
                        }
                    }
                } else if (localVps.isNotBlank()) {
                    isProxyChecking = false
                    proxyVerifiedOk = true
                    Toast.makeText(context, "تم تفعيل بروكسي VPS المحلي", Toast.LENGTH_SHORT).show()
                    clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true) {
                        runCatching { webViewRef.get()?.clearCache(false) }
                        webViewRef.get()?.reload()
                    }
                } else {
                    isProxyChecking = false
                    proxyVerifiedOk = false
                    Toast.makeText(
                        context,
                        if (fetchOk) {
                            "لا يوجد بروكسي أو عقدة توراي مفعّلة في تطبيق الأدمن حالياً"
                        } else {
                            "تعذر جلب إعدادات البروكسي من الخادم — تأكد من الاتصال وتحديث الخادم"
                        },
                        Toast.LENGTH_LONG
                    ).show()
                    webViewRef.get()?.reload()
                }
            }
        } else {
            isProxyEnabled = false
            isProxyChecking = false
            proxyVerifiedOk = null
            proxyEnabledRef.set(false)
            tunnelProxyFailureCount.set(0)
            tunnelProxyTrippedUntilMs.set(0L)
            tunnelFallbackNotified.set(false)
            Toast.makeText(context, "تم إيقاف البروكسي / توراي", Toast.LENGTH_SHORT).show()
            clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true) {
                runCatching { webViewRef.get()?.clearCache(false) }
                webViewRef.get()?.reload()
            }
        }
    }

    fun activateVlessNodeInBrowser(node: CloudflareClient.RemoteBrowserProxyConfig) {
        if (!VlessWsProxyEngine.isVlessWsTlsSupported(node)) {
            Toast.makeText(
                context,
                "هذا الخادم غير متاح في الوضع المدمج",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        cfBlockedHosts.clear()
        tunnelProxyFailureCount.set(0)
        tunnelProxyTrippedUntilMs.set(0L)
        tunnelFallbackNotified.set(false)
        activeAdminProxy = node
        activeAdminProxyRef.set(node)
        isProxyEnabled = true
        proxyEnabledRef.set(true)
        isProxyChecking = true
        proxyVerifiedOk = null
        showV2RaySheet = false
        // Instant fast start (< 100ms) using cached/learned per-host strategies — no slow blocking double-probe!
        applyWebViewVlessProxyOverride(node) { usedNativeProxy ->
            isProxyChecking = false
            if (usedNativeProxy || LocalVlessHttpProxy.isRunning()) {
                proxyVerifiedOk = true
                vlessNodeTestResults = vlessNodeTestResults + (node.id to (true to "يعمل"))
                Toast.makeText(context, "تم تشغيل توراي فوراً", Toast.LENGTH_SHORT).show()
                runCatching { webViewRef.get()?.clearCache(false) }
                webViewRef.get()?.reload()
            } else {
                proxyVerifiedOk = false
                vlessNodeTestResults = vlessNodeTestResults + (node.id to (false to "تعذر تشغيل الوسيط المحلي"))
                clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = false)
                Toast.makeText(context, "تعذر تشغيل توراي حالياً", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handleV2RayButtonTap() {
        val currentIsVlessActive = isProxyEnabled && activeAdminProxy?.type == "vless"
        if (currentIsVlessActive) {
            // Open quick selector & controls sheet when already active so user can switch node, open external app, or turn off
            loadVlessNodesFromServer()
            showV2RaySheet = true
            return
        }
        val cached = vlessNodes
        if (cached.isNotEmpty()) {
            if (cached.size == 1) {
                activateVlessNodeInBrowser(cached.first())
            } else {
                val activeFirst = cached.firstOrNull { it.isActive } ?: cached.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) }
                if (activeFirst != null) {
                    activateVlessNodeInBrowser(activeFirst)
                } else {
                    showV2RaySheet = true
                }
            }
            return
        }
        isProxyChecking = true
        loadVlessNodesFromServer { ok, list, _, err ->
            isProxyChecking = false
            if (!ok) {
                Toast.makeText(context, err ?: "تعذر جلب عقد توراي", Toast.LENGTH_SHORT).show()
                showV2RaySheet = true
            } else if (list.isEmpty()) {
                Toast.makeText(context, "لا توجد عقد توراي مفعّلة في تطبيق الأدمن حالياً", Toast.LENGTH_LONG).show()
                showV2RaySheet = true
            } else {
                val preferred = list.firstOrNull { it.isActive } ?: list.firstOrNull { VlessWsProxyEngine.isVlessWsTlsSupported(it) } ?: list.first()
                activateVlessNodeInBrowser(preferred)
            }
        }
    }

    fun triggerManualScanAndCapture() {
        if (!isCaptureActive) {
            onToggleCapture(true)
        }
        webViewRef.get()?.evaluateJavascript(M3U_BROWSER_SNIFFER_JS, null)
        if (eligibleDisplayStreams.isNotEmpty() || capturedStreams.isNotEmpty()) {
            showCapturedDrawer = true
        } else {
            Toast.makeText(context, "الالتقاط نشط — اضغط على الفيديو للتشغيل أو التصفح", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(isUrlEditing) {
        if (isUrlEditing) {
            runCatching { urlFocusRequester.requestFocus() }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposedRef.set(true)
            vlessStartJobRef.getAndSet(null)?.cancel()
            // Instant return when Global V2Ray Mode is OFF; keep alive seamlessly when Global Mode is ON.
            GlobalV2RayManager.releaseAfterM3uExit(context)
            try {
                webViewRef.get()?.apply {
                    stopLoading()
                    removeJavascriptInterface("AlmahalaSniffer")
                    destroy()
                }
            } catch (_: Throwable) {}
            webViewRef.set(null)
            tunnelClientCache.clear()
        }
    }

    if (showV2RaySheet) {
        val currentVlessId = if (isProxyEnabled && activeAdminProxy?.type == "vless") activeAdminProxy?.id.orEmpty() else ""
        AlertDialog(
            onDismissRequest = { showV2RaySheet = false },
            containerColor = surfaceBg,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFF06B6D4))
                        Text(
                            text = "اتصال توراي",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            color = textPrimary
                        )
                    }
                    IconButton(onClick = { loadVlessNodesFromServer() }, enabled = !isVlessLoading, modifier = Modifier.size(32.dp)) {
                        if (isVlessLoading) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = Color(0xFF06B6D4), modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = Color(0xFF06B6D4), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (vlessNodes.isEmpty()) {
                        Text(
                            text = if (isVlessLoading) "جاري جلب عقد توراي من الخادم..." else "لا توجد عقد توراي مفعّلة حالياً — أضف أو فعّل عقدة من تطبيق الأدمن (قسم توراي / البروكسي).",
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.sp,
                            color = textSecondary
                        )
                    } else {
                        vlessNodes.forEachIndexed { index, node ->
                            val isRunningThis = currentVlessId == node.id
                            val wsSupported = VlessWsProxyEngine.isVlessWsTlsSupported(node)
                            val testRes = vlessNodeTestResults[node.id]
                            val isTestingThis = testingVlessNodeId == node.id
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isRunningThis) Color(0xFF06B6D4).copy(alpha = 0.14f) else inputBg,
                                border = BorderStroke(1.dp, if (isRunningThis) Color(0xFF06B6D4) else borderColor),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "خادم توراي #${index + 1}",
                                                fontFamily = TajawalFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "اتصال مشفّر",
                                                fontFamily = TajawalFontFamily,
                                                fontSize = 10.5.sp,
                                                color = textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isRunningThis) {
                                            Text(
                                                text = "يعمل",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF06B6D4)
                                            )
                                        }
                                    }

                                    if (isTestingThis || testRes != null) {
                                        Text(
                                            text = if (isTestingThis) "جاري فحص الاتصال..." else testRes!!.second,
                                            fontFamily = TajawalFontFamily,
                                            fontSize = 10.5.sp,
                                            color = when {
                                                isTestingThis -> Color(0xFFF59E0B)
                                                testRes?.first == true -> Color(0xFF10B981)
                                                else -> Color(0xFFEF4444)
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Button(
                                            onClick = { activateVlessNodeInBrowser(node) },
                                            enabled = wsSupported,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color(0xFF06B6D4),
                                                contentColor = Color.White
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f).height(34.dp)
                                        ) {
                                            Text(
                                                text = if (wsSupported) {
                                                    if (isRunningThis) "إعادة ربط" else "تشغيل"
                                                } else "غير متاح",
                                                fontFamily = TajawalFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.5.sp
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                testingVlessNodeId = node.id
                                                coroutineScope.launch(Dispatchers.IO) {
                                                    val (ok, _, msg) = VlessWsProxyEngine.probeVlessWsEndToEnd(node)
                                                    withContext(Dispatchers.Main) {
                                                        testingVlessNodeId = null
                                                        vlessNodeTestResults = vlessNodeTestResults + (node.id to (ok to msg))
                                                    }
                                                }
                                            },
                                            enabled = !isTestingThis,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Text("فحص", fontFamily = TajawalFontFamily, fontSize = 11.sp, maxLines = 1)
                                        }
                                    }
                                    if (wsSupported) {
                                        val probeTargetUrl = addressText.trim().takeIf {
                                            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                                        } ?: "https://movie.vodu.me/"
                                        val probeHostLabel = runCatching { Uri.parse(probeTargetUrl).host.orEmpty() }
                                            .getOrDefault("")
                                            .ifBlank { "movie.vodu.me" }
                                        OutlinedButton(
                                            onClick = {
                                                testingVlessNodeId = node.id
                                                coroutineScope.launch(Dispatchers.IO) {
                                                    val (ok, _, msg) = VlessWsProxyEngine.probeUrlThroughVless(node, probeTargetUrl)
                                                    withContext(Dispatchers.Main) {
                                                        testingVlessNodeId = null
                                                        vlessNodeTestResults = vlessNodeTestResults + (node.id to (ok to msg))
                                                    }
                                                }
                                            },
                                            enabled = !isTestingThis,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            modifier = Modifier.fillMaxWidth().height(32.dp)
                                        ) {
                                            Text(
                                                text = "فحص الوصول إلى $probeHostLabel",
                                                fontFamily = TajawalFontFamily,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (currentVlessId.isNotBlank()) {
                    TextButton(
                        onClick = {
                            if (GlobalV2RayManager.isAdminGlobalForced) {
                                showV2RaySheet = false
                                Toast.makeText(context, "الوضع العام مُفعّل حالياً من الإدارة", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            isProxyEnabled = false
                            isProxyChecking = false
                            proxyVerifiedOk = null
                            proxyEnabledRef.set(false)
                            tunnelProxyFailureCount.set(0)
                            tunnelProxyTrippedUntilMs.set(0L)
                            showV2RaySheet = false
                            if (GlobalV2RayManager.isLocalGlobalEnabled) {
                                GlobalV2RayManager.setLocalGlobalEnabled(context, false, null)
                            }
                            Toast.makeText(context, "تم إيقاف نفق توراي", Toast.LENGTH_SHORT).show()
                            clearWebViewVlessProxyOverride(stopLoopback = true, clearActiveNode = true, forceStopEvenIfGlobal = true) {
                                runCatching { webViewRef.get()?.clearCache(false) }
                                webViewRef.get()?.reload()
                            }
                        }
                    ) {
                        Text("إيقاف توراي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFFEF4444))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showV2RaySheet = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = textSecondary)
                }
            }
        )
    }

    if (showVpsConfigDialog) {
        AlertDialog(
            onDismissRequest = { showVpsConfigDialog = false },
            containerColor = surfaceBg,
            title = {
                Text(
                    text = "خادم البروكسي الخارجي (VPS)",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "أدخل رابط خادم البروكسي الخارجي (خارج Cloudflare) لتجاوز حظر CF Worker access not allowed بشكل كامل، أو اتركه فارغاً لاستخدام البروكسي المدمج.",
                        fontFamily = TajawalFontFamily,
                        fontSize = 12.sp,
                        color = textSecondary
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = vpsInputText,
                            onValueChange = { vpsInputText = it },
                            placeholder = { Text("https://proxy.example.com", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val normalized = vpsInputText.trim().trimEnd('/')
                        customVpsProxyUrl = normalized
                        prefs.edit().putString(KEY_EXTERNAL_VPS_PROXY_URL, normalized).apply()
                        cfBlockedHosts.clear()
                        showVpsConfigDialog = false
                        if (normalized.isNotBlank() && !isProxyEnabled) {
                            isProxyEnabled = true
                            proxyEnabledRef.set(true)
                        }
                        webViewRef.get()?.reload()
                        Toast.makeText(
                            context,
                            if (normalized.isNotBlank()) "تم تفعيل خادم البروكسي الخارجي" else "تمت العودة للبروكسي الافتراضي",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) {
                    Text("حفظ", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = primaryBlue)
                }
            },
            dismissButton = {
                TextButton(onClick = { showVpsConfigDialog = false }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = textSecondary)
                }
            }
        )
    }

    Dialog(
        onDismissRequest = {
            when {
                customFullscreenView != null -> {
                    runCatching { customFullscreenCallback?.onCustomViewHidden() }
                    customFullscreenView = null
                    customFullscreenCallback = null
                }
                showCapturedDrawer -> showCapturedDrawer = false
                webViewRef.get()?.canGoBack() == true -> webViewRef.get()?.goBack()
                else -> onDismiss()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true,
            securePolicy = AppSettingsManager.composeSecurePolicy()
        )
    ) {
        AppSettingsManager.EnforceSecureDialogWindow()
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 14.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // 1. Clean Top Browser Bar: [Home] + [Wide LTR URL Box (Shield inside start, Clear/Search inside end)] + [Compact Capture/Pause Icon Pill]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(subtleBg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { goHomeGoogle() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Home,
                                        contentDescription = "الرئيسية",
                                        tint = primaryBlue,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }

                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (movieSites.isNotEmpty()) Color(0xFF7C3AED).copy(alpha = 0.14f)
                                                else Color.Transparent
                                            )
                                            .clickable {
                                                if (movieSites.isEmpty()) {
                                                    Toast.makeText(context, "لا توجد مواقع أفلام مضافة من الأدمن بعد", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    showBrowserSitesMenu = true
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MovieFilter,
                                            contentDescription = "مواقع الأفلام",
                                            tint = if (movieSites.isNotEmpty()) Color(0xFFA855F7) else textSecondary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                        if (movieSites.size > 1) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF22C55E))
                                                    .border(1.dp, Color.White, CircleShape)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showBrowserSitesMenu,
                                        onDismissRequest = { showBrowserSitesMenu = false }
                                    ) {
                                        movieSites.forEach { site ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = site.name,
                                                        fontFamily = TajawalFontFamily,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(Icons.Default.Movie, contentDescription = null, tint = Color(0xFFA855F7), modifier = Modifier.size(18.dp))
                                                },
                                                onClick = {
                                                    showBrowserSitesMenu = false
                                                    navigateToSiteUrl(site.url)
                                                }
                                            )
                                        }
                                    }
                                }

                                // Compact Icon-Only V2Ray (توراي) Launch / Switcher Button
                                val isVlessActiveNow = isProxyEnabled && activeAdminProxy?.type == "vless"
                                val v2rayTint = when {
                                    isProxyChecking && activeAdminProxy?.type == "vless" -> Color(0xFFF59E0B)
                                    isVlessActiveNow && proxyVerifiedOk == true -> Color(0xFF06B6D4)
                                    isVlessActiveNow && proxyVerifiedOk == false -> Color(0xFFEF4444)
                                    isVlessActiveNow -> Color(0xFF06B6D4)
                                    vlessNodes.isNotEmpty() -> Color(0xFF0EA5E9)
                                    else -> textSecondary
                                }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isVlessActiveNow) Color(0xFF06B6D4).copy(alpha = 0.18f)
                                            else if (vlessNodes.isNotEmpty()) Color(0xFF0EA5E9).copy(alpha = 0.10f)
                                            else Color.Transparent
                                        )
                                        .combinedClickable(
                                            onClick = { handleV2RayButtonTap() },
                                            onLongClick = {
                                                loadVlessNodesFromServer()
                                                showV2RaySheet = true
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isProxyChecking && activeAdminProxy?.type == "vless") {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = v2rayTint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Bolt,
                                            contentDescription = "تشغيل في توراي",
                                            tint = v2rayTint,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    if (isVlessActiveNow) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(if (proxyVerifiedOk == false) Color(0xFFEF4444) else Color(0xFF22C55E))
                                                .border(1.dp, Color.White, CircleShape)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(inputBg)
                                        .border(
                                            1.dp,
                                            if (isUrlEditing) primaryBlue else borderColor,
                                            RoundedCornerShape(18.dp)
                                        )
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    val shieldTint = when {
                                        isProxyChecking -> Color(0xFFF59E0B)
                                        isProxyEnabled && proxyVerifiedOk == true && (customVpsProxyUrl.isNotBlank() || activeAdminProxy != null) -> Color(0xFF0EA5E9)
                                        isProxyEnabled && proxyVerifiedOk == false -> Color(0xFFEF4444)
                                        isProxyEnabled && (customVpsProxyUrl.isNotBlank() || activeAdminProxy != null) -> Color(0xFF0EA5E9)
                                        isProxyEnabled -> Color(0xFFF59E0B)
                                        else -> textSecondary
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .combinedClickable(
                                                onClick = { toggleProxyShield() },
                                                onLongClick = { showVpsConfigDialog = true }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isProxyChecking) {
                                            CircularProgressIndicator(
                                                strokeWidth = 2.dp,
                                                color = shieldTint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = if (isProxyEnabled) Icons.Default.Shield else Icons.Default.Security,
                                                contentDescription = "تبديل البروكسي",
                                                tint = shieldTint,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            if (isUrlEditing) {
                                                BasicTextField(
                                                    value = addressText,
                                                    onValueChange = { addressText = it },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                    keyboardActions = KeyboardActions(onSearch = { navigateToInput() }),
                                                    textStyle = TextStyle(
                                                        fontSize = 12.5.sp,
                                                        color = textPrimary,
                                                        fontWeight = FontWeight.Medium
                                                    ),
                                                    cursorBrush = SolidColor(primaryBlue),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .focusRequester(urlFocusRequester)
                                                        .onFocusChanged { st ->
                                                            if (!st.isFocused && isUrlEditing) {
                                                                isUrlEditing = false
                                                            }
                                                        },
                                                    decorationBox = { inner ->
                                                        if (addressText.isEmpty()) {
                                                            Text(
                                                                text = "https://www.google.com",
                                                                fontSize = 12.sp,
                                                                color = textSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        inner()
                                                    }
                                                )
                                            } else {
                                                Text(
                                                    text = addressText.ifBlank { "https://www.google.com" },
                                                    fontSize = 12.5.sp,
                                                    color = if (addressText.isBlank()) textSecondary else textPrimary,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { isUrlEditing = true }
                                                )
                                            }
                                        }
                                    }

                                    if (addressText.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    addressText = ""
                                                    isUrlEditing = true
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Clear,
                                                contentDescription = "مسح",
                                                tint = textSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .clickable { navigateToInput() },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Search,
                                                contentDescription = "بحث",
                                                tint = primaryBlue,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }

                                // Compact Icon-Only Capture + Pause Pill (34dp height, zero explanatory text)
                                Surface(
                                    shape = RoundedCornerShape(17.dp),
                                    color = if (isCaptureActive) Color(0xFF10B981).copy(alpha = 0.14f) else inputBg,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isCaptureActive) Color(0xFF10B981).copy(alpha = 0.55f) else borderColor
                                    ),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Row(
                                            modifier = Modifier
                                                .height(34.dp)
                                                .clickable { triggerManualScanAndCapture() }
                                                .padding(horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            if (probingUrls.isNotEmpty()) {
                                                CircularProgressIndicator(
                                                    color = Color(0xFF10B981),
                                                    strokeWidth = 1.8.dp,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.PhotoCamera,
                                                    contentDescription = "التقاط",
                                                    tint = if (isCaptureActive) Color(0xFF10B981) else primaryBlue,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            if (eligibleDisplayStreams.isNotEmpty() || capturedStreams.isNotEmpty()) {
                                                Text(
                                                    text = "${eligibleDisplayStreams.size}",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isCaptureActive) Color(0xFF059669) else primaryBlue
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .height(16.dp)
                                                .background(borderColor)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .height(34.dp)
                                                .clickable { onToggleCapture(!isCaptureActive) }
                                                .padding(horizontal = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = if (isCaptureActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = if (isCaptureActive) "إيقاف مؤقت" else "استئناف",
                                                tint = if (isCaptureActive) Color(0xFFD97706) else Color(0xFF10B981),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (loadProgress in 1..99) {
                                LinearProgressIndicator(
                                    progress = { loadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth().height(2.5.dp),
                                    color = primaryBlue,
                                    trackColor = borderColor
                                )
                            } else {
                                HorizontalDivider(color = borderColor, thickness = 0.8.dp)
                            }

                            // 2. Embedded WebView displaying website with full screen space (with RenderProcessGone & BFCache black-screen protection)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .background(Color.White)
                            ) {
                                key(webViewRecreateNonce) {
                                    AndroidView(
                                        modifier = Modifier.fillMaxSize(),
                                        factory = { ctx ->
                                            FrameLayout(ctx).apply {
                                                layoutParams = ViewGroup.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                )
                                                setBackgroundColor(AndroidColor.WHITE)
                                                val wv = WebView(ctx).apply {
                                                    layoutParams = FrameLayout.LayoutParams(
                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                    )
                                                    setBackgroundColor(AndroidColor.WHITE)
                                                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                                    isFocusable = true
                                                    isFocusableInTouchMode = true
                                                    onResume()
                                                    resumeTimers()
                                                    webViewRef.set(this)
                                                    CookieManager.getInstance().setAcceptCookie(true)
                                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                                    settings.apply {
                                                        javaScriptEnabled = true
                                                        domStorageEnabled = true
                                                        databaseEnabled = true
                                                        mediaPlaybackRequiresUserGesture = false
                                                        loadsImagesAutomatically = true
                                                        useWideViewPort = true
                                                        loadWithOverviewMode = true
                                                        builtInZoomControls = true
                                                        displayZoomControls = false
                                                        setSupportMultipleWindows(true)
                                                        javaScriptCanOpenWindowsAutomatically = true
                                                        allowContentAccess = true
                                                        allowFileAccess = true
                                                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                                        cacheMode = WebSettings.LOAD_DEFAULT
                                                        userAgentString = M3U_SNIFFER_USER_AGENT
                                                    }
                                                    addJavascriptInterface(
                                                        M3uWebSnifferJsBridge(
                                                            onUrlFound = { foundUrl, isHistoryPerf ->
                                                                mainHandler.post { handleDetectedUrl(foundUrl, fromHistoryPerf = isHistoryPerf) }
                                                            },
                                                            onVideoTapGestureCb = { pageHref, hasVisibleBlob ->
                                                                mainHandler.post {
                                                                    if (pageHref.isNotBlank() && pageHref != lastNavigatedUrlRef.get()) {
                                                                        resetPageMediaGeneration(pageHref)
                                                                    }
                                                                    preTapUrlsSnapshot.clear()
                                                                    preTapUrlsSnapshot.addAll(currentPageDetectedUrls)
                                                                    val genAtTap = currentPageGeneration.get()
                                                                    lastUserVideoTapAtMs.set(System.currentTimeMillis())
                                                                    if (hasVisibleBlob) {
                                                                        mainHandler.postDelayed({
                                                                            if (currentPageGeneration.get() == genAtTap && !directLaunchLock.get()) {
                                                                                val curPageStream = currentPageLatestPlayableUrl.get()
                                                                                if (curPageStream.isNotBlank() &&
                                                                                    currentPageDetectedUrls.contains(curPageStream) &&
                                                                                    !stalePreviousPageUrls.contains(curPageStream)
                                                                                ) {
                                                                                    launchDirectStreamToPlayer(curPageStream, pageTitleState)
                                                                                }
                                                                            }
                                                                        }, 420L)
                                                                    }
                                                                }
                                                            },
                                                            onVideoTappedCb = { tappedUrl, tappedTitle, pageHref ->
                                                                mainHandler.post {
                                                                    if (pageHref.isNotBlank() && pageHref != lastNavigatedUrlRef.get()) {
                                                                        resetPageMediaGeneration(pageHref)
                                                                    }
                                                                    lastUserVideoTapAtMs.set(System.currentTimeMillis())
                                                                    val cleanTapped = unwrapWebProxyTargetUrl(tappedUrl)
                                                                    val fmt = detectCapturedMediaFormat(cleanTapped)
                                                                    if (isDirectPlayableVideoFormat(fmt) && !isLikelyHlsSegmentChunk(cleanTapped)) {
                                                                        launchDirectStreamToPlayer(cleanTapped, tappedTitle)
                                                                    }
                                                                }
                                                            },
                                                            onSpaRouteChangedCb = { newHref ->
                                                                mainHandler.post {
                                                                    resetPageMediaGeneration(newHref)
                                                                }
                                                            },
                                                            onSubtitleFoundCb = { subUrl, subLabel, subLang ->
                                                                mainHandler.post {
                                                                    M3uSubtitleManager.registerBrowserSubtitleCandidate(
                                                                        rawUrl = subUrl,
                                                                        label = subLabel,
                                                                        lang = subLang
                                                                    )
                                                                }
                                                            },
                                                            onPageMetadataCb = { rawSmartTitle, pageHref ->
                                                                mainHandler.post {
                                                                    val cleaned = cleanExtractedMovieTitle(rawSmartTitle, pageHref.ifBlank { pageUrlState })
                                                                    if (cleaned.isNotBlank()) {
                                                                        smartPageTitle = cleaned
                                                                    }
                                                                }
                                                            }
                                                        ),
                                                        "AlmahalaSniffer"
                                                    )
                                                    webChromeClient = object : WebChromeClient() {
                                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                            loadProgress = newProgress
                                                        }
                                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                                            if (!title.isNullOrBlank()) currentPageTitle = title.trim()
                                                        }
                                                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                                            if (view == null) {
                                                                callback?.onCustomViewHidden()
                                                                return
                                                            }
                                                            customFullscreenCallback?.onCustomViewHidden()
                                                            customFullscreenView = view
                                                            customFullscreenCallback = callback
                                                        }
                                                        override fun onHideCustomView() {
                                                            customFullscreenView = null
                                                            customFullscreenCallback = null
                                                            mainHandler.post {
                                                                webViewRef.get()?.apply {
                                                                    visibility = View.VISIBLE
                                                                    onResume()
                                                                    invalidate()
                                                                }
                                                            }
                                                        }
                                                        override fun onCreateWindow(
                                                            view: WebView?,
                                                            isDialog: Boolean,
                                                            isUserGesture: Boolean,
                                                            resultMsg: Message?
                                                        ): Boolean {
                                                            val transport = resultMsg?.obj as? WebView.WebViewTransport
                                                            if (transport != null) {
                                                                val tempWebView = WebView(view?.context ?: ctx)
                                                                tempWebView.settings.javaScriptEnabled = true
                                                                var handled = false
                                                                val cleanupTask = Runnable {
                                                                    if (!handled) {
                                                                        handled = true
                                                                        runCatching {
                                                                            tempWebView.stopLoading()
                                                                            tempWebView.destroy()
                                                                        }
                                                                    }
                                                                }
                                                                mainHandler.postDelayed(cleanupTask, 8000L)
                                                                tempWebView.webViewClient = object : WebViewClient() {
                                                                    private fun forwardUrl(raw: String): Boolean {
                                                                        if (handled) return true
                                                                        handled = true
                                                                        mainHandler.removeCallbacks(cleanupTask)
                                                                        val resolved = resolveWebNavigationUrl(raw)
                                                                        mainHandler.post {
                                                                            if (resolved != null) {
                                                                                val fmt = detectCapturedMediaFormat(resolved)
                                                                                if (isDirectPlayableVideoFormat(fmt) && !isLikelyHlsSegmentChunk(resolved)) {
                                                                                    launchDirectStreamToPlayer(resolved, pageTitleState)
                                                                                } else if (fmt != null) {
                                                                                    handleDetectedUrl(resolved)
                                                                                } else {
                                                                                    webViewRef.get()?.loadUrl(resolved)
                                                                                }
                                                                            }
                                                                            runCatching {
                                                                                tempWebView.stopLoading()
                                                                                tempWebView.destroy()
                                                                            }
                                                                        }
                                                                        return true
                                                                    }
                                                                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                                                        return forwardUrl(req?.url?.toString().orEmpty())
                                                                    }
                                                                    override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                                                        if (!url.isNullOrBlank() && !url.equals("about:blank", ignoreCase = true)) {
                                                                            forwardUrl(url)
                                                                        }
                                                                    }
                                                                }
                                                                transport.webView = tempWebView
                                                                resultMsg.sendToTarget()
                                                                return true
                                                            }
                                                            val hit = view?.hitTestResult
                                                            if (hit?.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                                                                val directResolved = resolveWebNavigationUrl(hit.extra.orEmpty())
                                                                if (directResolved != null) {
                                                                    mainHandler.post {
                                                                        val fmt = detectCapturedMediaFormat(directResolved)
                                                                        if (isDirectPlayableVideoFormat(fmt) && !isLikelyHlsSegmentChunk(directResolved)) {
                                                                            launchDirectStreamToPlayer(directResolved, pageTitleState)
                                                                        } else if (fmt != null) {
                                                                            handleDetectedUrl(directResolved)
                                                                        } else {
                                                                            webViewRef.get()?.loadUrl(directResolved)
                                                                        }
                                                                    }
                                                                    return true
                                                                }
                                                            }
                                                            return false
                                                        }
                                                    }
                                                    webViewClient = object : WebViewClient() {
                                                        private fun resolveRedirectLocation(baseUrl: String, loc: String): String {
                                                            val cleanRaw = stripCfwrQueryParam(loc.trim())
                                                            if (cleanRaw.isEmpty()) return ""
                                                            val abs = runCatching {
                                                                if (cleanRaw.startsWith("http://", ignoreCase = true) || cleanRaw.startsWith("https://", ignoreCase = true)) {
                                                                    cleanRaw
                                                                } else {
                                                                    URI(baseUrl).resolve(cleanRaw).toString()
                                                                }
                                                            }.getOrDefault(cleanRaw)
                                                            return resolveWebNavigationUrl(abs) ?: stripCfwrQueryParam(abs)
                                                        }

                                                        private fun buildProxyHttpResponse(
                                                            resp: okhttp3.Response,
                                                            isCloudflareProxy: Boolean,
                                                            requestOrigin: String = ""
                                                        ): WebResourceResponse? {
                                                            val body = resp.body
                                                            if (body == null || resp.code !in 200..599 || resp.code == 204 || resp.code == 304) {
                                                                resp.close()
                                                                return null
                                                            }
                                                            val rawCt = resp.header("Content-Type") ?: "application/octet-stream"
                                                            val mime = rawCt.substringBefore(';').trim().ifBlank { "text/html" }
                                                            val charset = rawCt
                                                                .substringAfter("charset=", "")
                                                                .substringBefore(';')
                                                                .replace("\"", "")
                                                                .replace("'", "")
                                                                .trim()
                                                                .ifBlank { "UTF-8" }
                                                            val contentEncoding = resp.header("Content-Encoding").orEmpty().trim().lowercase()
                                                            val canDecompressEncoding = contentEncoding.isEmpty() ||
                                                                contentEncoding == "gzip" ||
                                                                contentEncoding == "deflate"
                                                            val headersMap = HashMap<String, String>()
                                                            var hasAcao = false
                                                            resp.headers.forEach { (hk, hv) ->
                                                                val hkl = hk.lowercase()
                                                                if (hkl == "access-control-allow-origin") hasAcao = true
                                                                val excluded = hkl == "x-frame-options" ||
                                                                    hkl == "content-security-policy" ||
                                                                    hkl == "content-security-policy-report-only" ||
                                                                    (hkl == "content-encoding" && canDecompressEncoding) ||
                                                                    hkl == "transfer-encoding" ||
                                                                    (hkl == "content-length" && canDecompressEncoding) ||
                                                                    (isCloudflareProxy && (
                                                                        hkl == "cross-origin-opener-policy" ||
                                                                            hkl == "cross-origin-embedder-policy" ||
                                                                            hkl == "cross-origin-resource-policy" ||
                                                                            hkl == "x-proxy-set-cookie" ||
                                                                            hkl == "x-proxy-final-url" ||
                                                                            hkl == "x-proxy-cf-blocked"
                                                                        ))
                                                                if (!excluded) {
                                                                    headersMap[hk] = hv
                                                                }
                                                            }
                                                            if (!hasAcao && isCloudflareProxy) {
                                                                if (requestOrigin.isNotBlank()) {
                                                                    headersMap["Access-Control-Allow-Origin"] = requestOrigin
                                                                    headersMap["Access-Control-Allow-Credentials"] = "true"
                                                                    headersMap["Vary"] = "Origin"
                                                                } else {
                                                                    headersMap["Access-Control-Allow-Origin"] = "*"
                                                                }
                                                            }
                                                            val stream = when (contentEncoding) {
                                                                "gzip" -> runCatching { GZIPInputStream(body.byteStream()) }.getOrElse { body.byteStream() }
                                                                "deflate" -> runCatching { InflaterInputStream(body.byteStream()) }.getOrElse { body.byteStream() }
                                                                else -> body.byteStream()
                                                            }
                                                            return WebResourceResponse(
                                                                mime,
                                                                charset,
                                                                resp.code,
                                                                resp.message.ifBlank { "OK" },
                                                                headersMap,
                                                                stream
                                                            )
                                                        }

                                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                            val raw = request?.url?.toString().orEmpty()
                                                            val cleanDirect = unwrapWebProxyTargetUrl(raw)
                                                            val directFmt = detectCapturedMediaFormat(cleanDirect)
                                                            if (isDirectPlayableVideoFormat(directFmt) && !isLikelyHlsSegmentChunk(cleanDirect)) {
                                                                mainHandler.post { launchDirectStreamToPlayer(cleanDirect, pageTitleState) }
                                                                return true
                                                            }
                                                            if (directFmt != null) {
                                                                mainHandler.post { handleDetectedUrl(cleanDirect) }
                                                                return true
                                                            }
                                                            val resolved = resolveWebNavigationUrl(raw)
                                                            if (resolved == null) {
                                                                return true
                                                            }
                                                            if (!resolved.equals(raw, ignoreCase = false)) {
                                                                view?.loadUrl(resolved)
                                                                return true
                                                            }
                                                            return false
                                                        }

                                                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                                            super.onPageStarted(view, url, favicon)
                                                            if (!url.isNullOrBlank()) {
                                                                val cleaned = unwrapWebProxyTargetUrl(url)
                                                                resetPageMediaGeneration(cleaned)
                                                            }
                                                        }

                                                        override fun onPageCommitVisible(view: WebView?, url: String?) {
                                                            super.onPageCommitVisible(view, url)
                                                            view?.apply {
                                                                visibility = View.VISIBLE
                                                                setBackgroundColor(AndroidColor.WHITE)
                                                                onResume()
                                                                resumeTimers()
                                                                invalidate()
                                                                evaluateJavascript(M3U_BROWSER_SNIFFER_JS, null)
                                                            }
                                                            canGoBack = view?.canGoBack() == true
                                                            canGoForward = view?.canGoForward() == true
                                                        }

                                                        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                                            mainHandler.post {
                                                                if (webViewRef.get() === view) {
                                                                    webViewRef.set(null)
                                                                }
                                                                runCatching {
                                                                    (view?.parent as? ViewGroup)?.removeView(view)
                                                                    view?.destroy()
                                                                }
                                                                webViewRecreateNonce++
                                                            }
                                                            return true
                                                        }

                                                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                                            val rawReqUrl = request?.url?.toString().orEmpty()
                                                            val u = stripCfwrQueryParam(rawReqUrl)
                                                            val uPathLower = u.lowercase().substringBefore('?').substringBefore('#')
                                                            if (uPathLower.endsWith(".srt") || uPathLower.endsWith(".vtt") || uPathLower.endsWith(".ass") || uPathLower.endsWith(".ssa")) {
                                                                M3uSubtitleManager.registerBrowserSubtitleUrl(u)
                                                            }
                                                            if (detectCapturedMediaFormat(u) != null) {
                                                                mainHandler.post { handleDetectedUrl(u, fromHistoryPerf = false) }
                                                            }
                                                            val reqMethod = request?.method ?: "GET"
                                                            val reqHost = runCatching { Uri.parse(u).host?.lowercase().orEmpty() }.getOrDefault("")
                                                            val adminCfg = activeAdminProxyRef.get()
                                                            val isTunnelProxy = adminCfg != null && (
                                                                ((adminCfg.type == "socks5" || adminCfg.type == "http" || adminCfg.type == "https") &&
                                                                    adminCfg.host.isNotBlank() &&
                                                                    adminCfg.port in 1..65535) ||
                                                                    VlessWsProxyEngine.isVlessWsTlsSupported(adminCfg)
                                                            )
                                                            val activeVps = customVpsProxyUrlRef.get().trim().trimEnd('/')
                                                                .ifBlank { if (adminCfg?.type == "vps") adminCfg.vpsUrl.trim().trimEnd('/') else "" }

                                                            // When Chromium native ProxyController override is active for VLESS,
                                                            // let Chromium itself handle TLS, HTTP/2, Brotli, POST/PUT/OPTIONS, CORS, Cookies, and WebSockets directly!
                                                            if (vlessProxyOverrideActiveRef.get() && LocalVlessHttpProxy.isRunning()) {
                                                                return super.shouldInterceptRequest(view, request)
                                                            }
                                                            val activeTunnelUsable = isTunnelProxy &&
                                                                System.currentTimeMillis() >= tunnelProxyTrippedUntilMs.get()
                                                            val reqOrigin = request?.requestHeaders?.entries
                                                                ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }
                                                                ?.value
                                                                ?.trim()
                                                                .orEmpty()
                                                            if (
                                                                proxyEnabledRef.get() &&
                                                                (reqMethod.equals("GET", ignoreCase = true) || reqMethod.equals("HEAD", ignoreCase = true)) &&
                                                                (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) &&
                                                                !u.startsWith(workerBaseUrl, ignoreCase = true) &&
                                                                (activeVps.isBlank() || !u.startsWith(activeVps, ignoreCase = true)) &&
                                                                (activeTunnelUsable || activeVps.isNotBlank() || !shouldBypassWebProxyForHost(u)) &&
                                                                (activeTunnelUsable || activeVps.isNotBlank() || !cfBlockedHosts.contains(reqHost))
                                                            ) {
                                                                val isMainFrame = request?.isForMainFrame == true
                                                                try {
                                                                    if (activeTunnelUsable && adminCfg != null) {
                                                                        val (redirClient, noRedirClient) = getTunnelClientsForProxy(adminCfg)
                                                                        val directReq = Request.Builder().url(u).apply {
                                                                            if (reqMethod.equals("HEAD", ignoreCase = true)) head() else get()
                                                                            request?.requestHeaders?.forEach { (k, v) ->
                                                                                val kl = k.lowercase()
                                                                                if (kl != "accept-encoding" && kl != "if-none-match" && kl != "if-modified-since") {
                                                                                    addHeader(k, v)
                                                                                }
                                                                            }
                                                                            val ck = runCatching { CookieManager.getInstance().getCookie(u).orEmpty() }.getOrDefault("")
                                                                            if (ck.isNotBlank() && request?.requestHeaders?.keys?.none { it.equals("Cookie", ignoreCase = true) } != false) {
                                                                                addHeader("Cookie", ck)
                                                                            }
                                                                        }.build()
                                                                        val client = if (isMainFrame) noRedirClient else redirClient
                                                                        val resp = client.newCall(directReq).execute()
                                                                        tunnelProxyFailureCount.set(0)
                                                                        val respSetCookies = resp.headers("Set-Cookie")
                                                                        if (respSetCookies.isNotEmpty()) {
                                                                            runCatching {
                                                                                val cm = CookieManager.getInstance()
                                                                                for (sc in respSetCookies) cm.setCookie(u, sc)
                                                                                cm.flush()
                                                                            }
                                                                        }
                                                                        val isRedirectCode = resp.code == 301 || resp.code == 302 || resp.code == 303 || resp.code == 307 || resp.code == 308
                                                                        if (isMainFrame && isRedirectCode) {
                                                                            val loc = resp.header("Location")?.trim().orEmpty()
                                                                            resp.close()
                                                                            val resolvedLoc = resolveRedirectLocation(u, loc)
                                                                            if (resolvedLoc.startsWith("http://", ignoreCase = true) || resolvedLoc.startsWith("https://", ignoreCase = true)) {
                                                                                val safeJsUrl = org.json.JSONObject.quote(resolvedLoc)
                                                                                val redirectHtml = "<!doctype html><html><head><meta charset='utf-8'><script>window.location.replace($safeJsUrl);</script></head><body></body></html>"
                                                                                return WebResourceResponse("text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), redirectHtml.byteInputStream(Charsets.UTF_8))
                                                                            }
                                                                            return null
                                                                        }
                                                                        val webResp = buildProxyHttpResponse(resp, isCloudflareProxy = false, requestOrigin = reqOrigin)
                                                                        if (webResp != null) return webResp
                                                                    } else {
                                                                        val manualParam = if (isMainFrame) "&manual_redirect=1" else ""
                                                                        val proxiedUrl = if (activeVps.isNotBlank()) {
                                                                            "$activeVps/proxy?url=${Uri.encode(u)}&raw=1$manualParam"
                                                                        } else {
                                                                            "$workerBaseUrl/api/web-proxy?url=${Uri.encode(u)}&raw=1$manualParam"
                                                                        }
                                                                        val reqBuilder = Request.Builder().url(proxiedUrl)
                                                                        if (reqMethod.equals("HEAD", ignoreCase = true)) {
                                                                            reqBuilder.head()
                                                                        }
                                                                        request?.requestHeaders?.forEach { (k, v) ->
                                                                            val kl = k.lowercase()
                                                                            if (kl == "accept" || kl == "range" || kl == "accept-language" || kl == "user-agent") {
                                                                                reqBuilder.addHeader(k, v)
                                                                            } else if (kl == "referer") {
                                                                                reqBuilder.addHeader("X-Proxy-Referer", v)
                                                                            }
                                                                        }
                                                                        val cookieStr = runCatching { CookieManager.getInstance().getCookie(u).orEmpty() }.getOrDefault("")
                                                                        if (cookieStr.isNotBlank()) {
                                                                            reqBuilder.addHeader("X-Proxy-Cookie", cookieStr)
                                                                        }
                                                                        val client = if (isMainFrame) noRedirectDirectHttpClient else directHttpClient
                                                                        val resp = client.newCall(reqBuilder.build()).execute()
                                                                        val setCookies = resp.headers("X-Proxy-Set-Cookie")
                                                                        if (setCookies.isNotEmpty()) {
                                                                            runCatching {
                                                                                val cm = CookieManager.getInstance()
                                                                                for (sc in setCookies) {
                                                                                    cm.setCookie(u, sc)
                                                                                }
                                                                                cm.flush()
                                                                            }
                                                                        }
                                                                        val isCfBlockedHeader = resp.header("X-Proxy-Cf-Blocked") == "1"
                                                                        if (isCfBlockedHeader) {
                                                                            resp.close()
                                                                            if (reqHost.isNotBlank() && activeVps.isBlank()) {
                                                                                cfBlockedHosts.add(reqHost)
                                                                                if (isMainFrame) {
                                                                                    mainHandler.post {
                                                                                        Toast.makeText(
                                                                                            context,
                                                                                            "الموقع يحظر Cloudflare — أضف بروكسي SOCKS5 أو VPS في تطبيق الأدمن",
                                                                                            Toast.LENGTH_LONG
                                                                                        ).show()
                                                                                    }
                                                                                }
                                                                            }
                                                                            return super.shouldInterceptRequest(view, request)
                                                                        }
                                                                        if (resp.header("X-Proxy-Failed") == "1") {
                                                                            resp.close()
                                                                            return super.shouldInterceptRequest(view, request)
                                                                        }
                                                                        val isRedirectCode = resp.code == 301 || resp.code == 302 || resp.code == 303 || resp.code == 307 || resp.code == 308
                                                                        if (isMainFrame && isRedirectCode) {
                                                                            val loc = resp.header("Location")?.trim().orEmpty()
                                                                            resp.close()
                                                                            if (loc.contains("ref=cfwr", ignoreCase = true) && activeVps.isBlank()) {
                                                                                if (reqHost.isNotBlank()) cfBlockedHosts.add(reqHost)
                                                                                return super.shouldInterceptRequest(view, request)
                                                                            }
                                                                            val resolvedLoc = resolveRedirectLocation(u, loc)
                                                                            if (resolvedLoc.startsWith("http://", ignoreCase = true) || resolvedLoc.startsWith("https://", ignoreCase = true)) {
                                                                                val safeJsUrl = org.json.JSONObject.quote(resolvedLoc)
                                                                                val redirectHtml = "<!doctype html><html><head><meta charset='utf-8'><script>window.location.replace($safeJsUrl);</script></head><body></body></html>"
                                                                                return WebResourceResponse(
                                                                                    "text/html",
                                                                                    "UTF-8",
                                                                                    200,
                                                                                    "OK",
                                                                                    mapOf("Cache-Control" to "no-store"),
                                                                                    redirectHtml.byteInputStream(Charsets.UTF_8)
                                                                                )
                                                                            }
                                                                            return null
                                                                        }
                                                                        if (resp.code == 502 || resp.code == 504) {
                                                                            resp.close()
                                                                            return super.shouldInterceptRequest(view, request)
                                                                        }
                                                                        val webResp = buildProxyHttpResponse(resp, isCloudflareProxy = true, requestOrigin = reqOrigin)
                                                                        if (webResp != null) return webResp
                                                                    }
                                                                } catch (_: Throwable) {
                                                                    if (activeTunnelUsable && isMainFrame) {
                                                                        val fails = tunnelProxyFailureCount.incrementAndGet()
                                                                        if (fails >= 5) {
                                                                            tunnelProxyTrippedUntilMs.set(System.currentTimeMillis() + 15_000L)
                                                                            if (tunnelFallbackNotified.compareAndSet(false, true)) {
                                                                                mainHandler.post {
                                                                                    Toast.makeText(
                                                                                        context,
                                                                                        "البروكسي غير مستجيب — تم التحويل التلقائي لمدة 15 ثانية",
                                                                                        Toast.LENGTH_SHORT
                                                                                    ).show()
                                                                                }
                                                                            }
                                                                        } else {
                                                                            mainHandler.post {
                                                                                Toast.makeText(
                                                                                    context,
                                                                                    "تعذر الاتصال عبر البروكسي، جاري إعادة المحاولة...",
                                                                                    Toast.LENGTH_SHORT
                                                                                ).show()
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            return super.shouldInterceptRequest(view, request)
                                                        }

                                                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                                            super.doUpdateVisitedHistory(view, url, isReload)
                                                            if (!url.isNullOrBlank()) {
                                                                val cleaned = unwrapWebProxyTargetUrl(url)
                                                                if (cleaned != lastNavigatedUrlRef.get()) {
                                                                    resetPageMediaGeneration(cleaned)
                                                                }
                                                            }
                                                            canGoBack = view?.canGoBack() == true
                                                            canGoForward = view?.canGoForward() == true
                                                        }

                                                        override fun onPageFinished(view: WebView?, url: String?) {
                                                            super.onPageFinished(view, url)
                                                            runCatching { CookieManager.getInstance().flush() }
                                                            if (!url.isNullOrBlank()) {
                                                                val cleaned = unwrapWebProxyTargetUrl(url)
                                                                if (!cleaned.equals("about:blank", ignoreCase = true)) {
                                                                    if (!isUrlEditing) {
                                                                        addressText = cleaned
                                                                    }
                                                                    onUrlChanged(cleaned)
                                                                }
                                                            }
                                                            view?.apply {
                                                                visibility = View.VISIBLE
                                                                setBackgroundColor(AndroidColor.WHITE)
                                                                invalidate()
                                                                evaluateJavascript(M3U_BROWSER_SNIFFER_JS, null)
                                                            }
                                                            canGoBack = view?.canGoBack() == true
                                                            canGoForward = view?.canGoForward() == true
                                                        }
                                                    }
                                                    loadUrl(addressText)
                                                }
                                                addView(wv)
                                            }
                                        },
                                        update = { container ->
                                            val wv = container.getChildAt(0) as? WebView
                                            if (wv != null) {
                                                webViewRef.set(wv)
                                                if (customFullscreenView == null && wv.visibility != View.VISIBLE) {
                                                    wv.visibility = View.VISIBLE
                                                    wv.invalidate()
                                                }
                                            }
                                        }
                                    )
                                }

                                val fsView = customFullscreenView
                                if (fsView != null) {
                                    AndroidView(
                                        modifier = Modifier.fillMaxSize().background(Color.Black),
                                        factory = { fsCtx ->
                                            FrameLayout(fsCtx).apply {
                                                layoutParams = ViewGroup.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                )
                                                setBackgroundColor(AndroidColor.BLACK)
                                                (fsView.parent as? ViewGroup)?.removeView(fsView)
                                                addView(
                                                    fsView,
                                                    FrameLayout.LayoutParams(
                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                    )
                                                )
                                            }
                                        }
                                    )
                                }

                                // Expandable captured links drawer showing Resolution, Duration, Audio+Video & Copy Link
                                if (showCapturedDrawer && capturedStreams.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                                        color = surfaceBg.copy(alpha = 0.98f),
                                        border = BorderStroke(1.dp, borderColor),
                                        shadowElevation = 8.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 320.dp)
                                            .align(Alignment.TopCenter)
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "الروابط الملتقطة (${eligibleDisplayStreams.size})",
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = textPrimary
                                                    )
                                                    if (skippedShortCount > 0) {
                                                        Text(
                                                            text = if (onlyOver10Min) "تم استبعاد $skippedShortCount مقطع أقل من 10 دقائق" else "يتم عرض كل المقاطع والروابط",
                                                            fontSize = 10.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = textSecondary
                                                        )
                                                    }
                                                }
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (skippedShortCount > 0 || !onlyOver10Min) {
                                                        Surface(
                                                            onClick = { onlyOver10Min = !onlyOver10Min },
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = if (onlyOver10Min) primaryBlue.copy(alpha = 0.14f) else Color(0xFFF59E0B).copy(alpha = 0.16f),
                                                            border = BorderStroke(1.dp, if (onlyOver10Min) primaryBlue.copy(alpha = 0.4f) else Color(0xFFF59E0B))
                                                        ) {
                                                            Text(
                                                                text = if (onlyOver10Min) "عرض <10د ($skippedShortCount)" else "فوق 10د فقط",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = if (onlyOver10Min) primaryBlue else Color(0xFFD97706),
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                    if (capturedStreams.isNotEmpty()) {
                                                        Surface(
                                                            onClick = {
                                                                onClearCaptured()
                                                                showCapturedDrawer = false
                                                                Toast.makeText(context, "تم تنظيف القائمة", Toast.LENGTH_SHORT).show()
                                                            },
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = Color(0xFFEF4444).copy(alpha = 0.12f),
                                                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.30f)),
                                                            modifier = Modifier.size(26.dp)
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    imageVector = Icons.Default.DeleteSweep,
                                                                    contentDescription = "تنظيف القائمة",
                                                                    tint = Color(0xFFDC2626),
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                    IconButton(onClick = { showCapturedDrawer = false }, modifier = Modifier.size(26.dp)) {
                                                        Icon(Icons.Default.Close, contentDescription = null, tint = textSecondary, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            }
                                            if (eligibleDisplayStreams.isEmpty()) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 18.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = "لا توجد روابط فوق 10 دقائق بصوت وصورة حتى الآن",
                                                        fontSize = 11.5.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = textSecondary
                                                    )
                                                }
                                            } else {
                                                LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                                    items(eligibleDisplayStreams, key = { it.url }) { stream ->
                                                        Surface(
                                                            onClick = {
                                                                val resolvedTitle = cleanExtractedMovieTitle(
                                                                    smartPageTitle.ifBlank { stream.title }.ifBlank { pageTitleState },
                                                                    pageUrlState
                                                                ).ifBlank { stream.title }
                                                                pendingPlayerTransfer = stream.copy(title = resolvedTitle)
                                                            },
                                                            shape = RoundedCornerShape(12.dp),
                                                            color = subtleBg,
                                                            border = BorderStroke(1.dp, borderColor),
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Column(
                                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                                verticalArrangement = Arrangement.spacedBy(5.dp)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = primaryBlue.copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = stream.formatLabel,
                                                                            fontSize = 9.5.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            color = primaryBlue,
                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                    if (stream.resolutionLabel.isNotBlank()) {
                                                                        Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF7C3AED).copy(alpha = 0.14f)) {
                                                                            Text(
                                                                                text = stream.resolutionLabel,
                                                                                fontSize = 9.5.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = if (isDark) Color(0xFFC4B5FD) else Color(0xFF6D28D9),
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                            )
                                                                        }
                                                                    }
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF0EA5E9).copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = if (!stream.probeCompleted) "جاري الفحص..." else formatCapturedDuration(stream.durationSec, stream.isLive),
                                                                            fontSize = 9.5.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            fontFamily = TajawalFontFamily,
                                                                            color = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1),
                                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFF10B981).copy(alpha = 0.14f)) {
                                                                        Text(
                                                                            text = if (stream.hasAudio == true && stream.hasVideo == true) "صوت وصورة ✓" else "صوت وصورة",
                                                                            fontSize = 9.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            fontFamily = TajawalFontFamily,
                                                                            color = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857),
                                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                    Spacer(modifier = Modifier.weight(1f))
                                                                    Surface(
                                                                        onClick = { copyCapturedStreamUrl(context, stream.url) },
                                                                        shape = RoundedCornerShape(7.dp),
                                                                        color = surfaceBg,
                                                                        border = BorderStroke(1.dp, borderColor)
                                                                    ) {
                                                                        Row(
                                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                                            verticalAlignment = Alignment.CenterVertically,
                                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                                        ) {
                                                                            Icon(Icons.Default.ContentCopy, contentDescription = "نسخ الرابط", tint = primaryBlue, modifier = Modifier.size(12.dp))
                                                                            Text("نسخ", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = primaryBlue)
                                                                        }
                                                                    }
                                                                }
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Text(
                                                                        text = stream.url,
                                                                        fontSize = 10.5.sp,
                                                                        color = textSecondary,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis,
                                                                        modifier = Modifier.weight(1f)
                                                                    )
                                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(16.dp))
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

                            // 3. Compact Bottom Navigation Bar (48dp height, flat 20dp-22dp icons, no big circles)
                            HorizontalDivider(color = borderColor, thickness = 0.8.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .background(subtleBg)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceAround
                            ) {
                                IconButton(
                                    onClick = { webViewRef.get()?.goBack() },
                                    enabled = canGoBack,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowForward,
                                        contentDescription = "رجوع",
                                        tint = if (canGoBack) primaryBlue else textSecondary.copy(alpha = 0.35f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }

                                IconButton(
                                    onClick = { webViewRef.get()?.goForward() },
                                    enabled = canGoForward,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowBack,
                                        contentDescription = "تقدم",
                                        tint = if (canGoForward) primaryBlue else textSecondary.copy(alpha = 0.35f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }

                                IconButton(
                                    onClick = { webViewRef.get()?.reload() },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "تحديث",
                                        tint = primaryBlue,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }

                                IconButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "إغلاق",
                                        tint = Color(0xFFDC2626),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }

                    }
                }
            }
        }
    }

    pendingPlayerTransfer?.let { pending ->
        val detectedSubCount = M3uSubtitleManager.capturedBrowserSubUrls.size
        val hasArabicSiteSub = M3uSubtitleManager.capturedBrowserSubMeta.values.any { it.isArabic } ||
            M3uSubtitleManager.capturedBrowserSubUrls.any { SubtitleSmartEngine.isArabicSubtitleUrl(it) }
        AlertDialog(
            onDismissRequest = { pendingPlayerTransfer = null },
            containerColor = surfaceBg,
            title = {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Movie, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(22.dp))
                        Text(
                            text = "تحويل إلى المشغل العام",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = textPrimary
                        )
                    }
                }
            },
            text = {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "سوف يتم تحويل رابط الفلم إلى المشغل العام — تأكيد؟",
                            fontFamily = TajawalFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textPrimary
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = subtleBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "الفلم: ${pending.title.ifBlank { "فيديو مباشر" }}",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val metaParts = buildList {
                                    add(pending.formatLabel)
                                    if (pending.resolutionLabel.isNotBlank()) add(pending.resolutionLabel)
                                    val durLabel = if (pending.probeCompleted) formatCapturedDuration(pending.durationSec, pending.isLive) else ""
                                    if (durLabel.isNotBlank()) add(durLabel)
                                }.joinToString(" • ")
                                if (metaParts.isNotBlank()) {
                                    Text(
                                        text = metaParts,
                                        fontFamily = TajawalFontFamily,
                                        fontSize = 11.sp,
                                        color = textSecondary
                                    )
                                }
                                val subStatusText = when {
                                    hasArabicSiteSub -> "ترجمة الموقع: تم العثور على ترجمة عربية داخل الموقع ✓"
                                    detectedSubCount > 0 -> "ترجمة الموقع: تم العثور على $detectedSubCount ملف ترجمة داخل الصفحة"
                                    else -> "ترجمة الموقع: لا توجد ترجمة مضمّنة (سيبحث المحرك تلقائياً)"
                                }
                                Text(
                                    text = subStatusText,
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (hasArabicSiteSub) Color(0xFF16A34A) else textSecondary
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPlayerTransfer = null
                        runCatching {
                            webViewRef.get()?.evaluateJavascript(
                                "try{document.querySelectorAll('video,audio').forEach(function(m){m.pause();});}catch(e){}",
                                null
                            )
                        }
                        showCapturedDrawer = false
                        onConfirmConvertToPlayer(pending)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryBlue)
                ) {
                    Text("نعم", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPlayerTransfer = null }) {
                    Text("لا", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFDC2626))
                }
            }
        )
    }
}

private fun parseIpv4LiteralBytes(host: String): ByteArray? {
    val parts = host.trim().split('.')
    if (parts.size != 4) return null
    val out = ByteArray(4)
    for (i in 0..3) {
        val v = parts[i].toIntOrNull() ?: return null
        if (v !in 0..255) return null
        out[i] = v.toByte()
    }
    return out
}

private fun createSocks5hSocketFactory(
    proxyHost: String,
    proxyPort: Int,
    username: String,
    password: String
): SocketFactory {
    return object : SocketFactory() {
        private fun newTunnelSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val targetAddr = endpoint as? InetSocketAddress
                    ?: throw IOException("عنوان الوجهة غير صالح")
                val destHost = (targetAddr.hostString ?: targetAddr.hostName ?: "").trim()
                val destPort = targetAddr.port
                if (destHost.isEmpty() || destPort !in 1..65535) {
                    throw IOException("بيانات الوجهة غير صالحة للبروكسي")
                }

                val connectMs = if (timeout > 0) timeout.coerceIn(1500, 10_000) else 5000
                super.connect(InetSocketAddress(proxyHost, proxyPort), connectMs)

                val savedSoTimeout = runCatching { super.getSoTimeout() }.getOrDefault(0)
                try {
                    super.setSoTimeout(connectMs.coerceIn(3000, 8000))
                    val out = super.getOutputStream()
                    val inp = DataInputStream(super.getInputStream())

                    val hasAuth = username.isNotBlank()
                    if (hasAuth) {
                        out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
                    } else {
                        out.write(byteArrayOf(0x05, 0x01, 0x00))
                    }
                    out.flush()

                    val ver = inp.readUnsignedByte()
                    val method = inp.readUnsignedByte()
                    if (ver != 0x05) {
                        throw IOException("الخادم لا يدعم بروتوكول SOCKS5")
                    }
                    if (method == 0x02) {
                        val uBytes = username.toByteArray(Charsets.UTF_8)
                        val pBytes = password.toByteArray(Charsets.UTF_8)
                        if (uBytes.isEmpty() || uBytes.size > 255 || pBytes.size > 255) {
                            throw IOException("بيانات مصادقة البروكسي غير صالحة")
                        }
                        val authPkt = ByteArray(3 + uBytes.size + pBytes.size)
                        authPkt[0] = 0x01
                        authPkt[1] = uBytes.size.toByte()
                        System.arraycopy(uBytes, 0, authPkt, 2, uBytes.size)
                        authPkt[2 + uBytes.size] = pBytes.size.toByte()
                        System.arraycopy(pBytes, 0, authPkt, 3 + uBytes.size, pBytes.size)
                        out.write(authPkt)
                        out.flush()

                        val authVer = inp.readUnsignedByte()
                        val authStatus = inp.readUnsignedByte()
                        if (authVer != 0x01 || authStatus != 0x00) {
                            throw IOException("اسم المستخدم أو كلمة مرور البروكسي غير صحيحة")
                        }
                    } else if (method == 0xFF) {
                        throw IOException("البروكسي يرفض الاتصال بدون مصادقة")
                    } else if (method != 0x00) {
                        throw IOException("طريقة مصادقة SOCKS5 غير مدعومة ($method)")
                    }

                    val ipv4 = parseIpv4LiteralBytes(destHost)
                    val reqBytes: ByteArray = if (ipv4 != null) {
                        byteArrayOf(
                            0x05, 0x01, 0x00, 0x01,
                            ipv4[0], ipv4[1], ipv4[2], ipv4[3],
                            ((destPort ushr 8) and 0xFF).toByte(),
                            (destPort and 0xFF).toByte()
                        )
                    } else {
                        val hostBytes = destHost.toByteArray(Charsets.UTF_8)
                        if (hostBytes.size > 255) {
                            throw IOException("اسم النطاق طويل جداً")
                        }
                        ByteArray(7 + hostBytes.size).also { pkt ->
                            pkt[0] = 0x05
                            pkt[1] = 0x01
                            pkt[2] = 0x00
                            pkt[3] = 0x03
                            pkt[4] = hostBytes.size.toByte()
                            System.arraycopy(hostBytes, 0, pkt, 5, hostBytes.size)
                            pkt[5 + hostBytes.size] = ((destPort ushr 8) and 0xFF).toByte()
                            pkt[6 + hostBytes.size] = (destPort and 0xFF).toByte()
                        }
                    }
                    out.write(reqBytes)
                    out.flush()

                    val rVer = inp.readUnsignedByte()
                    val rRep = inp.readUnsignedByte()
                    inp.readUnsignedByte() // RSV
                    val rAtyp = inp.readUnsignedByte()
                    if (rVer != 0x05) {
                        throw IOException("رد غير صالح من بروكسي SOCKS5")
                    }
                    if (rRep != 0x00) {
                        val reason = when (rRep) {
                            0x02 -> "الاتصال محظور من البروكسي"
                            0x03 -> "الشبكة غير متاحة عبر البروكسي"
                            0x04 -> "تعذر الوصول للموقع عبر البروكسي"
                            0x05 -> "رفض البروكسي فتح المنفذ (قد يكون لتيليجرام فقط)"
                            0x06 -> "انتهت مهلة البروكسي"
                            else -> "رمز خطأ SOCKS5: $rRep"
                        }
                        throw IOException(reason)
                    }
                    when (rAtyp) {
                        0x01 -> inp.readFully(ByteArray(4))
                        0x03 -> inp.readFully(ByteArray(inp.readUnsignedByte()))
                        0x04 -> inp.readFully(ByteArray(16))
                        else -> throw IOException("نوع عنوان غير معروف من البروكسي")
                    }
                    inp.readFully(ByteArray(2)) // bound port
                    super.setSoTimeout(savedSoTimeout)
                } catch (e: Throwable) {
                    runCatching { close() }
                    if (e is IOException) throw e
                    throw IOException(e.message ?: "فشل نفق SOCKS5", e)
                }
            }
        }

        override fun createSocket(): Socket = newTunnelSocket()

        override fun createSocket(host: String, port: Int): Socket =
            newTunnelSocket().apply { connect(InetSocketAddress(host, port), 5000) }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            newTunnelSocket().apply {
                bind(InetSocketAddress(localHost, localPort))
                connect(InetSocketAddress(host, port), 5000)
            }

        override fun createSocket(host: InetAddress, port: Int): Socket =
            newTunnelSocket().apply { connect(InetSocketAddress(host, port), 5000) }

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            newTunnelSocket().apply {
                bind(InetSocketAddress(localAddress, localPort))
                connect(InetSocketAddress(address, port), 5000)
            }
    }
}

