package com.almahala.admin.ui.compose

import android.content.Context
import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.almahala.admin.model.AdminBroadcast
import com.almahala.admin.model.AdminBrowserProxyItem
import com.almahala.admin.model.AdminCallActivity
import com.almahala.admin.model.AdminCategorizedContent
import com.almahala.admin.model.AdminRoomPermissions
import com.almahala.admin.model.AdminStats
import com.almahala.admin.model.AdminUser
import com.almahala.admin.model.AppUpdateRelease
import com.almahala.admin.model.LiveRoomItem
import com.almahala.admin.model.R2MediaFile
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient
import com.almahala.admin.network.AdminVlessHelper
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AdminDashboardRoot(
    currentManager: AdminUser,
    isDark: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current

    var selectedTab by remember { mutableStateOf(0) } // 0: القيادة, 1: الحسابات, 2: الإشعارات, 3: البيانات, 4: النظام
    var isRefreshing by remember { mutableStateOf(false) }

    var stats by remember { mutableStateOf<AdminStats?>(null) }
    var recentUsers by remember { mutableStateOf(AdminApiClient.getCachedUsers(context).take(6)) }
    var allUsers by remember { mutableStateOf(AdminApiClient.getCachedUsers(context)) }
    var broadcasts by remember { mutableStateOf<List<AdminBroadcast>>(emptyList()) }
    var mediaFiles by remember { mutableStateOf<List<R2MediaFile>>(emptyList()) }
    var mediaTotalBytes by remember { mutableStateOf(0L) }
    var liveRooms by remember { mutableStateOf<List<LiveRoomItem>>(emptyList()) }
    var recentCalls by remember { mutableStateOf<List<AdminCallActivity>>(emptyList()) }
    var categorizedContent by remember { mutableStateOf(AdminCategorizedContent()) }
    var appUpdates by remember { mutableStateOf<List<AppUpdateRelease>>(emptyList()) }
    var browserProxies by remember { mutableStateOf<List<AdminBrowserProxyItem>>(emptyList()) }
    var proxyTabInitialFilter by remember { mutableStateOf("all") } // "all" | "vless" | "classic"
    var contentFilterUser by remember { mutableStateOf<AdminUser?>(null) }
    var isLoadingContent by remember { mutableStateOf(false) }
    var syncEpoch by remember { mutableIntStateOf(0) }
    val recentlyEditedUsers = remember { mutableStateMapOf<String, Pair<AdminUser, Long>>() }
    val adminScope = rememberCoroutineScope()

    fun mergeProtectedUsers(incoming: List<AdminUser>): List<AdminUser> {
        val nowMs = System.currentTimeMillis()
        val expiredKeys = recentlyEditedUsers.entries
            .filter { nowMs - it.value.second > 15_000L }
            .map { it.key }
        expiredKeys.forEach { recentlyEditedUsers.remove(it) }
        if (recentlyEditedUsers.isEmpty()) return incoming
        return incoming.map { item ->
            val keys = listOf(item.id, item.username, item.email)
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
            val protectedEntry = keys.firstNotNullOfOrNull { k -> recentlyEditedUsers[k] }
            if (protectedEntry != null && nowMs - protectedEntry.second <= 15_000L) {
                protectedEntry.first
            } else {
                item
            }
        }
    }

    fun syncAllData(showSpinner: Boolean = true, forceDeepSync: Boolean = false) {
        val requestEpoch = ++syncEpoch
        if (showSpinner) isRefreshing = true
        AdminApiClient.fetchStats(context) { ok, s, rec, err ->
            if (requestEpoch != syncEpoch) {
                if (showSpinner) isRefreshing = false
                return@fetchStats
            }
            if (ok && s != null) {
                val protectedRec = mergeProtectedUsers(rec)
                stats = s
                if (protectedRec.isNotEmpty() || recentUsers.isEmpty()) {
                    recentUsers = protectedRec
                }
                if (allUsers.isEmpty() && protectedRec.isNotEmpty()) {
                    allUsers = protectedRec
                    AdminApiClient.saveCachedUsers(context, protectedRec)
                }
            } else if (showSpinner && !err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
            if (showSpinner) isRefreshing = false
        }
        val onUsersLoaded: (Boolean, List<AdminUser>, String?) -> Unit = { ok, list, err ->
            if (requestEpoch == syncEpoch) {
                if (ok) {
                    if (list.isNotEmpty() && (list.size > 1 || allUsers.size <= 1)) {
                        val merged = mergeProtectedUsers(list)
                        allUsers = merged
                        AdminApiClient.saveCachedUsers(context, merged)
                    }
                } else if (showSpinner && !err.isNullOrBlank() && allUsers.isEmpty()) {
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (forceDeepSync) {
            AdminApiClient.forceSyncUsers(context, onUsersLoaded)
        } else {
            AdminApiClient.fetchUsers(context, onUsersLoaded)
        }
        AdminApiClient.fetchBroadcasts(context) { ok, list, _ ->
            if (ok) broadcasts = list
        }
        AdminApiClient.fetchMediaFiles(context) { ok, list, bytes, _ ->
            if (ok) {
                mediaFiles = list
                mediaTotalBytes = bytes
            }
        }
        AdminApiClient.fetchLiveRooms(context) { ok, list, _ ->
            if (ok) liveRooms = list
        }
        AdminApiClient.fetchRecentCalls(context) { ok, list, _ ->
            if (ok) recentCalls = list
        }
        AdminApiClient.fetchAppUpdates(context) { ok, list, _ ->
            if (ok) appUpdates = list
        }
        AdminApiClient.fetchBrowserProxies(context) { ok, list, _, _ ->
            if (ok) browserProxies = list
        }
        isLoadingContent = true
        val uidFilter = contentFilterUser?.let { it.id.ifBlank { it.username } }
        AdminApiClient.fetchCategorizedContent(context, uidFilter) { ok, bundle, _ ->
            isLoadingContent = false
            if (ok && bundle != null) {
                categorizedContent = bundle
            }
        }
    }

    fun refreshAllData() {
        syncAllData(showSpinner = true, forceDeepSync = true)
    }

    LaunchedEffect(contentFilterUser) {
        isLoadingContent = true
        val uidFilter = contentFilterUser?.let { it.id.ifBlank { it.username } }
        AdminApiClient.fetchCategorizedContent(context, uidFilter) { ok, bundle, _ ->
            isLoadingContent = false
            if (ok && bundle != null) {
                categorizedContent = bundle
            }
        }
    }

    LaunchedEffect(Unit) {
        syncAllData(showSpinner = true, forceDeepSync = true)
        while (true) {
            delay(120_000L)
            syncAllData(showSpinner = false, forceDeepSync = false)
        }
    }

    val bg = if (isDark) ConsoleBgDark else ConsoleBgLight
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            containerColor = bg,
            topBar = {
                Surface(color = panel) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = elevated,
                                    border = BorderStroke(1.dp, primaryAccent),
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Terminal,
                                            contentDescription = null,
                                            tint = primaryAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "المحله ادمن",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = primaryAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "ADMIN",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontFamily = TajawalFontFamily,
                                                color = primaryAccent,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = currentManager.email,
                                        fontSize = 11.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textMuted
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = elevated,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { refreshAllData() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isRefreshing) {
                                        CircularProgressIndicator(
                                            color = primaryAccent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "تحديث",
                                            tint = primaryAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = "مزامنة",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = border, thickness = 1.dp)
                    }
                }
            },
            bottomBar = {
                Surface(color = panel) {
                    Column(modifier = Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = border, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val navItems = listOf(
                                Triple(0, "القيادة", Icons.Default.Analytics),
                                Triple(1, "الحسابات", Icons.Default.People),
                                Triple(7, "البث", Icons.Default.LiveTv),
                                Triple(6, "Zego", Icons.Default.GraphicEq),
                                Triple(2, "الإشعارات", Icons.Default.Campaign),
                                Triple(3, "البيانات", Icons.Default.Dns),
                                Triple(5, "التحديث", Icons.Default.SystemUpdate),
                                Triple(4, "النظام", Icons.Default.Settings)
                            )
                            navItems.forEach { (idx, label, icon) ->
                                val selected = selectedTab == idx
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) primaryAccent.copy(alpha = 0.16f) else Color.Transparent,
                                    border = if (selected) BorderStroke(1.dp, primaryAccent.copy(alpha = 0.5f)) else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { selectedTab = idx }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 1.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = label,
                                            tint = if (selected) primaryAccent else textMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = label,
                                            fontSize = 9.sp,
                                            fontFamily = TajawalFontFamily,
                                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                            color = if (selected) primaryAccent else textMuted,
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
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                when (selectedTab) {
                    0 -> ConsoleCommandTab(
                        stats = stats,
                        recentUsers = recentUsers,
                        isDark = isDark,
                        onOpenUsers = { selectedTab = 1 },
                        onOpenBroadcasts = { selectedTab = 2 },
                        onOpenData = { selectedTab = 3 },
                        onOpenZegoMonitor = { selectedTab = 6 },
                        onOpenRoomMedia = { selectedTab = 7 },
                        onOpenPs1Games = { selectedTab = 9 }
                    )
                    1 -> AccountsConsoleTab(
                        users = allUsers,
                        isDark = isDark,
                        onInspectUserContent = { u ->
                            contentFilterUser = u
                            selectedTab = 3
                        },
                        onUserUpdated = { updated ->
                            syncEpoch++
                            val savedAt = System.currentTimeMillis()
                            listOf(updated.id, updated.username, updated.email)
                                .map { it.trim().lowercase() }
                                .filter { it.isNotBlank() }
                                .forEach { k -> recentlyEditedUsers[k] = updated to savedAt }
                            fun matchesUpdated(u: AdminUser): Boolean {
                                val uId = updated.id.trim()
                                val uName = updated.username.trim()
                                return (uId.isNotBlank() && u.id.trim().equals(uId, ignoreCase = true)) ||
                                    (uName.isNotBlank() && u.username.trim().equals(uName, ignoreCase = true))
                            }
                            allUsers = allUsers.map { if (matchesUpdated(it)) updated else it }
                            AdminApiClient.saveCachedUsers(context, allUsers)
                            recentUsers = recentUsers.map { if (matchesUpdated(it)) updated else it }
                            if (contentFilterUser != null && matchesUpdated(contentFilterUser!!)) {
                                contentFilterUser = updated
                            }
                            adminScope.launch {
                                delay(2500L)
                                syncAllData(showSpinner = false, forceDeepSync = false)
                            }
                        },
                        onUserDeleted = { deleted ->
                            val dId = deleted.id.trim().lowercase()
                            val dUn = deleted.username.trim().lowercase()
                            val dEm = deleted.email.trim().lowercase()
                            fun sameUser(u: AdminUser): Boolean {
                                return (dId.isNotBlank() && u.id.trim().lowercase() == dId) ||
                                    (dUn.isNotBlank() && u.username.trim().lowercase() == dUn) ||
                                    (dEm.isNotBlank() && u.email.trim().lowercase() == dEm)
                            }
                            allUsers = allUsers.filterNot(::sameUser)
                            if (allUsers.isNotEmpty()) {
                                AdminApiClient.saveCachedUsers(context, allUsers)
                            }
                            recentUsers = recentUsers.filterNot(::sameUser)
                            if (contentFilterUser != null && sameUser(contentFilterUser!!)) {
                                contentFilterUser = null
                            }
                            refreshAllData()
                        },
                        onRefresh = { refreshAllData() }
                    )
                    2 -> NotificationsConsoleTab(
                        broadcasts = broadcasts,
                        isDark = isDark,
                        onRefresh = { refreshAllData() }
                    )
                    3 -> CategorizedMonitorTab(
                        stats = stats,
                        content = categorizedContent,
                        mediaTotalBytes = mediaTotalBytes,
                        liveRooms = liveRooms,
                        filteredUser = contentFilterUser,
                        isLoadingContent = isLoadingContent,
                        isDark = isDark,
                        onClearUserFilter = { contentFilterUser = null },
                        onRefresh = { refreshAllData() }
                    )
                    4 -> SystemSettingsTab(
                        manager = currentManager,
                        stats = stats,
                        activeProxy = browserProxies.firstOrNull { it.isActive },
                        vlessCount = browserProxies.count { it.type == "vless" && it.isEnabled },
                        activeVless = browserProxies.firstOrNull { it.type == "vless" && it.isActive },
                        isDark = isDark,
                        onToggleTheme = onToggleTheme,
                        onOpenAppUpdates = { selectedTab = 5 },
                        onOpenProxyManager = {
                            proxyTabInitialFilter = "all"
                            selectedTab = 8
                        },
                        onOpenV2RayManager = {
                            proxyTabInitialFilter = "vless"
                            selectedTab = 8
                        },
                        onOpenPs1Games = { selectedTab = 9 },
                        onRefresh = { refreshAllData() },
                        onSignOut = onSignOut
                    )
                    5 -> AppUpdatesConsoleTab(
                        updates = appUpdates,
                        isDark = isDark,
                        onRefresh = { refreshAllData() }
                    )
                    6 -> ZegoDiagnosticsMonitorTab(isDark = isDark)
                    7 -> AdminRoomMediaTab(
                        users = allUsers,
                        isDark = isDark
                    )
                    8 -> AdminProxyManagerTab(
                        proxies = browserProxies,
                        initialFilter = proxyTabInitialFilter,
                        isDark = isDark,
                        onProxiesChanged = { updatedList -> browserProxies = updatedList },
                        onBack = { selectedTab = 4 }
                    )
                    9 -> AdminPs1GamesTab(
                        isDark = isDark,
                        onBack = { selectedTab = 0 }
                    )
                }
            }
        }
    }
}

@Composable
private fun ConsoleCommandTab(
    stats: AdminStats?,
    recentUsers: List<AdminUser>,
    isDark: Boolean,
    onOpenUsers: () -> Unit,
    onOpenBroadcasts: () -> Unit,
    onOpenData: () -> Unit,
    onOpenZegoMonitor: () -> Unit,
    onOpenRoomMedia: () -> Unit,
    onOpenPs1Games: () -> Unit
) {
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Server Health Telemetry Strip
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "حالة الخادم والارتباط المباشر",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "مرتبط فعلياً بقاعدة بيانات المحلة",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ServiceDotPill("D1", stats?.d1Healthy != false, textPrimary, elevated, border)
                        ServiceDotPill("R2", stats?.r2Healthy != false, textPrimary, elevated, border)
                        ServiceDotPill("KV", stats?.kvHealthy != false, textPrimary, elevated, border)
                    }
                }
            }
        }

        // Quick Shortcut Banner to Zego Audio/Video Monitor
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CommandCyan.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, CommandCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenZegoMonitor)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = CommandCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "تشخيص الصوت والكاميرا (Zego Monitor)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "مراقبة البث الحية للغرف والمكالمات واكتشاف الأخطاء فوراً",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }
                    Text(
                        text = "فتح",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = CommandCyan
                    )
                }
            }
        }

        // Quick Shortcut Banner to Room Media Manager (Movies .m3u / TV .m3u / Private .m3u/.ts/.m3u8/.mp4)
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = primaryAccent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenRoomMedia)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LiveTv,
                            contentDescription = null,
                            tint = primaryAccent,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "إدارة بث الغرف (M3U / TS / M3U8 / MP4)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "رفع وإدارة ملفات غرفة الأفلام، القنوات، والمشاهدة الخاصة",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }
                    Text(
                        text = "إدارة",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = primaryAccent
                    )
                }
            }
        }

        // Quick Shortcut Banner to PS1 Games Catalog Manager
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CommandGold.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, CommandGold.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenPs1Games)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = null,
                            tint = CommandGold,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "إدارة ألعاب PS1 (رفع ونشر الألعاب)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "إضافة الألعاب وأغلفتها لتظهر في زر تحميل الألعاب بالتطبيق الرئيسي",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }
                    Text(
                        text = "إدارة",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = CommandGold
                    )
                }
            }
        }

        // Primary Operational KPI Grid (2 columns x 3 rows)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConsoleKpiBox(
                        label = "إجمالي الحسابات",
                        value = "${stats?.usersTotal ?: 0}",
                        sub = "${stats?.usersOnline ?: 0} متصل حالياً",
                        accent = primaryAccent,
                        icon = Icons.Default.People,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenUsers,
                        modifier = Modifier.weight(1f)
                    )
                    ConsoleKpiBox(
                        label = "الإدارة والمشرفون",
                        value = "${(stats?.usersAdmins ?: 0) + (stats?.usersModerators ?: 0)}",
                        sub = "${stats?.usersAdmins ?: 0} أدمن • ${stats?.usersModerators ?: 0} مشرف",
                        accent = CommandGold,
                        icon = Icons.Default.Security,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenUsers,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConsoleKpiBox(
                        label = "المحظورون",
                        value = "${stats?.usersBanned ?: 0}",
                        sub = "حسابات موقوفة",
                        accent = CommandRose,
                        icon = Icons.Default.Block,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenUsers,
                        modifier = Modifier.weight(1f)
                    )
                    ConsoleKpiBox(
                        label = "الرسائل المتبادلة",
                        value = "${stats?.totalMessages ?: 0}",
                        sub = "${stats?.totalConversations ?: 0} محادثة",
                        accent = CommandCyan,
                        icon = Icons.Default.Message,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenData,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ConsoleKpiBox(
                        label = "الغرف والمكالمات",
                        value = "${stats?.activeRoomsTotal ?: 0}",
                        sub = "${stats?.activeCalls ?: 0} مكالمة • ${stats?.totalRoomViewers ?: 0} مشاهد",
                        accent = CommandViolet,
                        icon = Icons.Default.MeetingRoom,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenData,
                        modifier = Modifier.weight(1f)
                    )
                    ConsoleKpiBox(
                        label = "الإشعارات العامة",
                        value = "${stats?.totalBroadcasts ?: 0}",
                        sub = "${stats?.totalTvChannels ?: 0} قناة تلفاز",
                        accent = CommandGold,
                        icon = Icons.Default.Campaign,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        onClick = onOpenBroadcasts,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Storage & Data Volume Bar Panel
        item {
            val totalB = (stats?.r2TotalBytes ?: 0L).coerceAtLeast(1L)
            val avatarsRatio = ((stats?.r2AvatarsBytes ?: 0L).toFloat() / totalB.toFloat()).coerceIn(0f, 1f)
            val chatRatio = ((stats?.r2ChatMediaBytes ?: 0L).toFloat() / totalB.toFloat()).coerceIn(0f, 1f)
            val otherRatio = (1f - avatarsRatio - chatRatio).coerceIn(0f, 1f)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenData() }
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
                            Icon(Icons.Default.Storage, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(18.dp))
                            Text(
                                text = "حجم البيانات والتخزين السحابي (R2)",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                        }
                        Text(
                            text = formatByteSize(stats?.r2TotalBytes ?: 0L),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = TajawalFontFamily,
                            color = primaryAccent
                        )
                    }

                    // Segmented Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(elevated)
                    ) {
                        if (avatarsRatio > 0.01f) {
                            Box(modifier = Modifier.fillMaxHeight().weight(avatarsRatio).background(CommandEmerald))
                        }
                        if (chatRatio > 0.01f) {
                            Box(modifier = Modifier.fillMaxHeight().weight(chatRatio).background(CommandCyan))
                        }
                        if (otherRatio > 0.01f) {
                            Box(modifier = Modifier.fillMaxHeight().weight(otherRatio).background(CommandGold))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StorageLegendItem("الصور (${stats?.r2AvatarsCount ?: 0})", formatByteSize(stats?.r2AvatarsBytes ?: 0L), CommandEmerald, textPrimary, textMuted)
                        StorageLegendItem("الوسائط (${stats?.r2ChatMediaCount ?: 0})", formatByteSize(stats?.r2ChatMediaBytes ?: 0L), CommandCyan, textPrimary, textMuted)
                        StorageLegendItem("أخرى (${stats?.r2OtherCount ?: 0})", formatByteSize(stats?.r2OtherBytes ?: 0L), CommandGold, textPrimary, textMuted)
                    }
                }
            }
        }

        if (recentUsers.isNotEmpty()) {
            item {
                Text(
                    text = "أحدث الحسابات المسجلة",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
            }
            itemsIndexed(recentUsers, key = { idx, u -> "recent_${idx}_${u.id.ifBlank { u.username }}" }) { _, user ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenUsers() }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ConsoleUserAvatar(user, sizeDp = 38, isDark = isDark)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = user.displayName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (user.authProvider.equals("google", ignoreCase = true)) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = CommandCyan.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "Google",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = CommandCyan,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "@${user.username} • ${user.email.ifBlank { "حساب محلي" }}",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        ConsoleRoleBadge(user.roleArabic, user.role)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountsConsoleTab(
    users: List<AdminUser>,
    isDark: Boolean,
    onInspectUserContent: (AdminUser) -> Unit,
    onUserUpdated: (AdminUser) -> Unit = {},
    onUserDeleted: (AdminUser) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("all") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<AdminUser?>(null) }
    var deletingUser by remember { mutableStateOf<AdminUser?>(null) }
    var banningUser by remember { mutableStateOf<AdminUser?>(null) }

    val filtered = remember(users, searchQuery, filterMode) {
        val q = searchQuery.trim().lowercase()
        users.filter { u ->
            val matchesFilter = when (filterMode) {
                "online" -> u.isOnline
                "google" -> u.authProvider.equals("google", ignoreCase = true)
                "staff" -> u.role == "admin" || u.role == "moderator"
                "banned" -> u.isBanned
                else -> true
            }
            val matchesQuery = q.isEmpty() ||
                u.username.lowercase().contains(q) ||
                u.displayName.lowercase().contains(q) ||
                u.email.lowercase().contains(q) ||
                u.phone.lowercase().contains(q) ||
                u.id.lowercase().contains(q) ||
                u.authProvider.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "بحث بالاسم، المعرف، البريد أو الهاتف...",
                            fontFamily = TajawalFontFamily,
                            fontSize = 13.sp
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

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val filters = listOf(
                        "all" to "الكل (${users.size})",
                        "google" to "كوكل (${users.count { it.authProvider.equals("google", ignoreCase = true) }})",
                        "online" to "متصل (${users.count { it.isOnline }})",
                        "staff" to "إدارة (${users.count { it.role == "admin" || it.role == "moderator" }})",
                        "banned" to "محظور (${users.count { it.isBanned }})"
                    )
                    filters.forEach { (key, label) ->
                        val active = filterMode == key
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) primaryAccent.copy(alpha = 0.18f) else panel,
                            border = BorderStroke(1.dp, if (active) primaryAccent else border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { filterMode = key }
                        ) {
                            Text(
                                text = label,
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) primaryAccent else textMuted,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filtered.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "لا توجد حسابات مطابقة",
                                fontFamily = TajawalFontFamily,
                                fontSize = 14.sp,
                                color = textMuted
                            )
                        }
                    }
                } else {
                    itemsIndexed(filtered, key = { idx, u -> "${idx}_${u.id.ifBlank { u.username }}" }) { _, user ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = panel,
                            border = BorderStroke(1.dp, if (user.isBanned) CommandRose else border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editingUser = user }
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                // Vertical status strip
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .fillMaxHeight()
                                        .background(
                                            when {
                                                user.isBanned -> CommandRose
                                                user.isOnline -> CommandEmerald
                                                else -> border
                                            }
                                        )
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        ConsoleUserAvatar(user, sizeDp = 42, isDark = isDark)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = user.displayName,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (user.authProvider.equals("google", ignoreCase = true)) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = CommandCyan.copy(alpha = 0.16f)
                                                    ) {
                                                        Text(
                                                            text = "Google",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = CommandCyan,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                if (user.isBanned) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = CommandRose.copy(alpha = 0.2f)
                                                    ) {
                                                        Text(
                                                            text = "محظور",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = CommandRose,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                if (user.hiddenFromSearch) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = CommandGold.copy(alpha = 0.2f)
                                                    ) {
                                                        Text(
                                                            text = "مخفي",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            fontFamily = TajawalFontFamily,
                                                            color = CommandGold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = "@${user.username} • ${if (user.isOnline) "متصل الآن" else "غير متصل"}",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = if (user.isOnline) primaryAccent else textMuted
                                            )
                                            if (user.email.isNotBlank() || user.phone.isNotBlank()) {
                                                Text(
                                                    text = listOf(user.email, user.phone).filter { it.isNotBlank() }.joinToString(" • "),
                                                    fontSize = 11.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textMuted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!user.isSuperManager) {
                                                val rp = user.roomPermissions
                                                val visibleLabels = buildList {
                                                    if (rp.youtube) add("يوتيوب")
                                                    if (rp.movies) add("أفلام")
                                                    if (rp.tv) add("قنوات")
                                                    if (rp.m3u) add("M3U")
                                                }
                                                Text(
                                                    text = if (visibleLabels.isEmpty()) {
                                                        "الغرف: الكل مخفي"
                                                    } else {
                                                        "الغرف الظاهرة: ${visibleLabels.joinToString(" • ")}"
                                                    },
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (visibleLabels.isEmpty()) CommandRose else CommandCyan,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        ConsoleRoleBadge(user.roleArabic, user.role)
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = elevated,
                                            border = BorderStroke(1.dp, border),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { editingUser = user }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(Icons.Default.Edit, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("تعديل", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary, maxLines = 1)
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = CommandCyan.copy(alpha = 0.14f),
                                            border = BorderStroke(1.dp, CommandCyan.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onInspectUserContent(user) }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = CommandCyan, modifier = Modifier.size(14.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("المحتوى", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = CommandCyan, maxLines = 1)
                                            }
                                        }

                                        if (!user.isSuperManager) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (user.isBanned) CommandEmerald.copy(alpha = 0.16f) else CommandGold.copy(alpha = 0.16f),
                                                border = BorderStroke(1.dp, if (user.isBanned) CommandEmerald else CommandGold),
                                                modifier = Modifier
                                                    .weight(0.85f)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        if (user.isBanned) {
                                                            AdminApiClient.unbanUser(context, user.id.ifBlank { user.username }) { ok, err ->
                                                                if (ok) {
                                                                    Toast.makeText(context, "تم فك الحظر عن ${user.username}", Toast.LENGTH_SHORT).show()
                                                                    onRefresh()
                                                                } else {
                                                                    Toast.makeText(context, err ?: "فشل فك الحظر", Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        } else {
                                                            banningUser = user
                                                        }
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        if (user.isBanned) Icons.Default.CheckCircle else Icons.Default.Block,
                                                        contentDescription = null,
                                                        tint = if (user.isBanned) CommandEmerald else CommandGold,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text(
                                                        if (user.isBanned) "فك" else "حظر",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (user.isBanned) CommandEmerald else CommandGold,
                                                        maxLines = 1
                                                    )
                                                }
                                            }

                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = CommandRose.copy(alpha = 0.16f),
                                                border = BorderStroke(1.dp, CommandRose.copy(alpha = 0.7f)),
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { deletingUser = user }
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(16.dp))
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

        ExtendedFloatingActionButton(
            onClick = { showCreateDialog = true },
            containerColor = CommandEmerald,
            contentColor = Color(0xFF042F2E),
            shape = RoundedCornerShape(12.dp),
            icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
            text = {
                Text(
                    text = "إنشاء حساب",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
        )
    }

    if (showCreateDialog) {
        CreateUserDialog(
            onDismiss = { showCreateDialog = false },
            onCreated = {
                showCreateDialog = false
                onRefresh()
            }
        )
    }

    editingUser?.let { target ->
        EditUserDialog(
            user = target,
            onDismiss = { editingUser = null },
            onSaved = { updated ->
                if (updated != null) {
                    editingUser = null
                    onUserUpdated(updated)
                }
            }
        )
    }

    banningUser?.let { target ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { banningUser = null },
            title = { Text("حظر حساب @${target.username}", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "سيتم منع هذا المستخدم من الدخول أو إرسال الرسائل أو الاتصال فوراً.",
                        fontFamily = TajawalFontFamily,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("سبب الحظر (اختياري)", fontFamily = TajawalFontFamily) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        AdminApiClient.banUser(context, target.id.ifBlank { target.username }, reason) { ok, err ->
                            if (ok) {
                                Toast.makeText(context, "تم حظر الحساب", Toast.LENGTH_SHORT).show()
                                banningUser = null
                                onRefresh()
                            } else {
                                Toast.makeText(context, err ?: "فشل الحظر", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CommandRose)
                ) {
                    Text("تأكيد الحظر", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { banningUser = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }

    deletingUser?.let { target ->
        var isDeleting by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!isDeleting) deletingUser = null },
            title = { Text("حذف الحساب نهائياً", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = CommandRose) },
            text = {
                Text(
                    text = "هل تريد حذف حساب @${target.username} (${target.displayName}) نهائياً؟ سيتم إنهاء جلساته ومسحه من جميع السجلات.",
                    fontFamily = TajawalFontFamily,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !isDeleting,
                    onClick = {
                        isDeleting = true
                        AdminApiClient.deleteUser(
                            context = context,
                            targetIdOrUsername = target.id.ifBlank { target.username },
                            username = target.username,
                            email = target.email
                        ) { ok, err ->
                            isDeleting = false
                            if (ok) {
                                Toast.makeText(context, "تم حذف الحساب نهائياً", Toast.LENGTH_SHORT).show()
                                deletingUser = null
                                onUserDeleted(target)
                            } else {
                                Toast.makeText(context, err ?: "تعذر حذف الحساب", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CommandRose)
                ) {
                    Text(if (isDeleting) "جارٍ الحذف..." else "حذف نهائي", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(enabled = !isDeleting, onClick = { deletingUser = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }
}

@Composable
private fun CreateUserDialog(
    onDismiss: () -> Unit,
    onCreated: () -> Unit
) {
    val context = LocalContext.current
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf("member") }
    var roomPermissions by remember { mutableStateOf(AdminRoomPermissions()) }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إنشاء حساب جديد", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم (إنجليزي)", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("الاسم المعروض", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة المرور", fontFamily = TajawalFontFamily) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("البريد الإلكتروني (اختياري)", fontFamily = TajawalFontFamily) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف (اختياري)", fontFamily = TajawalFontFamily) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("الصلاحية:", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                RoleSelectorRow(selectedRole = selectedRole, onSelectRole = { selectedRole = it })
                RoomPermissionsSection(
                    roomPermissions = roomPermissions,
                    isSuperManagerTarget = false,
                    onChange = { roomPermissions = it }
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    if (username.trim().length < 3 || password.trim().length < 4) {
                        Toast.makeText(context, "أدخل اسم مستخدم (3+ أحرف) وكلمة مرور (4+ أحرف)", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    isSaving = true
                    AdminApiClient.createUser(
                        context = context,
                        username = username,
                        displayName = displayName,
                        password = password,
                        email = email,
                        phone = phone,
                        role = selectedRole,
                        roomPermissions = roomPermissions
                    ) { ok, _, err ->
                        isSaving = false
                        if (ok) {
                            Toast.makeText(context, "تم إنشاء الحساب بنجاح", Toast.LENGTH_SHORT).show()
                            onCreated()
                        } else {
                            Toast.makeText(context, err ?: "تعذر إنشاء الحساب", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            ) {
                Text(if (isSaving) "جارٍ الإنشاء..." else "إنشاء", fontFamily = TajawalFontFamily)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء", fontFamily = TajawalFontFamily) }
        }
    )
}

@Composable
private fun EditUserDialog(
    user: AdminUser,
    onDismiss: () -> Unit,
    onSaved: (AdminUser?) -> Unit
) {
    val context = LocalContext.current
    var displayName by remember(user.id) { mutableStateOf(user.displayName) }
    var email by remember(user.id) { mutableStateOf(user.email) }
    var phone by remember(user.id) { mutableStateOf(user.phone) }
    var newPassword by remember(user.id) { mutableStateOf("") }
    var selectedRole by remember(user.id, user.role) { mutableStateOf(user.role) }
    var hiddenFromSearch by remember(user.id, user.hiddenFromSearch) { mutableStateOf(user.hiddenFromSearch) }
    var roomPermissions by remember(user.id, user.roomPermissions) { mutableStateOf(user.roomPermissions) }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل @${user.username}", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("الاسم المعروض", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    enabled = !user.isSuperManager,
                    label = { Text("البريد الإلكتروني", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("كلمة مرور جديدة (اختياري)", fontFamily = TajawalFontFamily) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("الرتبة / الصلاحية:", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                RoleSelectorRow(
                    selectedRole = selectedRole,
                    enabled = !user.isSuperManager,
                    onSelectRole = { selectedRole = it }
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CommandGold.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, CommandGold.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { hiddenFromSearch = !hiddenFromSearch }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "إخفاء الحساب عن الآخرين",
                                fontFamily = TajawalFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp
                            )
                            Text(
                                text = "لن يظهر هذا الحساب لأي مستخدم ولا يمكن العثور عليه في البحث",
                                fontFamily = TajawalFontFamily,
                                fontSize = 10.5.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        Switch(
                            checked = hiddenFromSearch,
                            onCheckedChange = { hiddenFromSearch = it }
                        )
                    }
                }
                RoomPermissionsSection(
                    roomPermissions = roomPermissions,
                    isSuperManagerTarget = user.isSuperManager,
                    onChange = { roomPermissions = it }
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    isSaving = true
                    val targetEmail = if (user.isSuperManager) null else email
                    AdminApiClient.updateUserWithResult(
                        context = context,
                        targetIdOrUsername = user.id.ifBlank { user.username },
                        displayName = displayName,
                        email = targetEmail,
                        phone = phone,
                        newPassword = newPassword.ifBlank { null },
                        role = selectedRole,
                        isBanned = null,
                        banReason = null,
                        hiddenFromSearch = hiddenFromSearch,
                        roomPermissions = if (user.isSuperManager) null else roomPermissions
                    ) { ok, serverUser, err ->
                        isSaving = false
                        if (ok && serverUser != null) {
                            Toast.makeText(context, "تم حفظ التغييرات وتأكيدها من السيرفر", Toast.LENGTH_SHORT).show()
                            onSaved(serverUser)
                        } else {
                            Toast.makeText(context, err ?: "فشل تأكيد حفظ التعديلات على السيرفر", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            ) {
                Text(if (isSaving) "جارٍ الحفظ..." else "حفظ", fontFamily = TajawalFontFamily)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء", fontFamily = TajawalFontFamily) }
        }
    )
}

@Composable
private fun RoomPermissionsSection(
    roomPermissions: AdminRoomPermissions,
    isSuperManagerTarget: Boolean,
    onChange: (AdminRoomPermissions) -> Unit
) {
    val allShown = roomPermissions.youtube && roomPermissions.movies && roomPermissions.tv && roomPermissions.m3u
    val othersShown = roomPermissions.movies && roomPermissions.tv && roomPermissions.m3u

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = CommandCyan.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, CommandCyan.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "صلاحيات إظهار الغرف",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                    Text(
                        text = "الافتراضي: اليوتيوب ظاهر وبقية الغرف مخفية",
                        fontFamily = TajawalFontFamily,
                        fontSize = 10.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }

            if (isSuperManagerTarget) {
                Text(
                    text = "حساب مدير التطبيق يمتلك صلاحية إظهار جميع الغرف بشكل دائم.",
                    fontFamily = TajawalFontFamily,
                    fontSize = 11.sp,
                    color = CommandEmerald
                )
            } else {
                // Quick Master Show/Hide All & Show/Hide Other Rooms
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (allShown) CommandEmerald.copy(alpha = 0.22f) else CommandCyan.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, if (allShown) CommandEmerald else CommandCyan),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (allShown) {
                                    onChange(AdminRoomPermissions(youtube = true, movies = false, tv = false, m3u = false))
                                } else {
                                    onChange(AdminRoomPermissions(youtube = true, movies = true, tv = true, m3u = true))
                                }
                            }
                    ) {
                        Text(
                            text = if (allShown) "إخفاء بقية الغرف" else "إظهار جميع الغرف",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (allShown) CommandEmerald else CommandCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (!othersShown && !roomPermissions.youtube) CommandRose.copy(alpha = 0.2f) else Color(0xFF334155).copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, if (!othersShown && !roomPermissions.youtube) CommandRose else Color(0xFF64748B).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!roomPermissions.youtube && !othersShown) {
                                    onChange(AdminRoomPermissions(youtube = true, movies = false, tv = false, m3u = false))
                                } else {
                                    onChange(AdminRoomPermissions(youtube = false, movies = false, tv = false, m3u = false))
                                }
                            }
                    ) {
                        Text(
                            text = if (!roomPermissions.youtube && !othersShown) "إظهار اليوتيوب" else "إخفاء الكل",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (!roomPermissions.youtube && !othersShown) CommandEmerald else CommandRose,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                RoomVisibilityToggleRow(
                    title = "غرف اليوتيوب",
                    icon = Icons.Default.PlayCircleFilled,
                    isVisible = roomPermissions.youtube,
                    onToggle = { onChange(roomPermissions.copy(youtube = !roomPermissions.youtube)) }
                )
                RoomVisibilityToggleRow(
                    title = "غرفة الأفلام والمسلسلات",
                    icon = Icons.Default.Theaters,
                    isVisible = roomPermissions.movies,
                    onToggle = { onChange(roomPermissions.copy(movies = !roomPermissions.movies)) }
                )
                RoomVisibilityToggleRow(
                    title = "غرفة القنوات التلفزيونية",
                    icon = Icons.Default.Tv,
                    isVisible = roomPermissions.tv,
                    onToggle = { onChange(roomPermissions.copy(tv = !roomPermissions.tv)) }
                )
                RoomVisibilityToggleRow(
                    title = "غرفة المشاهدة الخاصة (M3U)",
                    icon = Icons.Default.PlaylistPlay,
                    isVisible = roomPermissions.m3u,
                    onToggle = { onChange(roomPermissions.copy(m3u = !roomPermissions.m3u)) }
                )
            }
        }
    }
}

@Composable
private fun RoomVisibilityToggleRow(
    title: String,
    icon: ImageVector,
    isVisible: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF0F172A).copy(alpha = 0.08f))
            .clickable { onToggle() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isVisible) CommandEmerald else Color(0xFF94A3B8),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = title,
                fontFamily = TajawalFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = if (isVisible) CommandEmerald.copy(alpha = 0.2f) else CommandRose.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, if (isVisible) CommandEmerald else CommandRose.copy(alpha = 0.7f)),
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { onToggle() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = null,
                    tint = if (isVisible) CommandEmerald else CommandRose,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (isVisible) "ظاهر" else "مخفي",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                    color = if (isVisible) CommandEmerald else CommandRose
                )
            }
        }
    }
}

@Composable
private fun RoleSelectorRow(
    selectedRole: String,
    enabled: Boolean = true,
    onSelectRole: (String) -> Unit
) {
    val roles = listOf("member" to "عضو", "moderator" to "مشرف", "admin" to "أدمن")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        roles.forEach { (key, label) ->
            val selected = selectedRole.equals(key, ignoreCase = true)
            FilterChip(
                selected = selected,
                enabled = enabled,
                onClick = { onSelectRole(key) },
                label = {
                    Text(label, fontFamily = TajawalFontFamily, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 12.sp)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun NotificationsConsoleTab(
    broadcasts: List<AdminBroadcast>,
    isDark: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("high") }
    var isSending by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = CommandGold)
                        Text(
                            text = "إرسال إشعار عام للتطبيق الرئيسي",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("عنوان الإشعار", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("نص الإشعار", fontFamily = TajawalFontFamily) },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("high" to "عاجل", "medium" to "مهم", "low" to "عادي").forEach { (k, label) ->
                            FilterChip(
                                selected = priority == k,
                                onClick = { priority = k },
                                label = { Text(label, fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Button(
                        enabled = !isSending,
                        onClick = {
                            if (title.isBlank() || content.isBlank()) {
                                Toast.makeText(context, "يرجى إدخال العنوان ونص الإشعار", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isSending = true
                            AdminApiClient.sendBroadcast(context, title, content, priority) { ok, err ->
                                isSending = false
                                if (ok) {
                                    title = ""
                                    content = ""
                                    Toast.makeText(context, "تم بث الإشعار بنجاح", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                } else {
                                    Toast.makeText(context, err ?: "فشل الإرسال", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color(0xFF042F2E)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isSending) "جارٍ الإرسال..." else "نشر الإشعار الآن",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "سجل الإشعارات (${broadcasts.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
        }

        items(broadcasts, key = { "${it.id}_${it.createdAt}" }) { item ->
            val stripeColor = when (item.priority) {
                "high" -> CommandRose
                "medium" -> CommandGold
                else -> CommandEmerald
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(modifier = Modifier.width(4.dp).fillMaxHeight().background(stripeColor))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    AdminApiClient.deleteBroadcast(context, item.id) { ok, err ->
                                        if (ok) {
                                            Toast.makeText(context, "تم حذف الإشعار", Toast.LENGTH_SHORT).show()
                                            onRefresh()
                                        } else {
                                            Toast.makeText(context, err ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(17.dp))
                            }
                        }
                        Text(text = item.content, fontSize = 12.sp, fontFamily = TajawalFontFamily, color = textMuted)
                        Text(text = formatTimestampArabic(item.createdAt), fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppUpdatesConsoleTab(
    updates: List<AppUpdateRelease>,
    isDark: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    val scope = rememberCoroutineScope()
    val latestCode = updates.maxOfOrNull { it.versionCode } ?: 16
    var selectedApkUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFileName by remember { mutableStateOf("") }
    var selectedFileSize by remember { mutableStateOf(0L) }
    var selectedApkPkg by remember { mutableStateOf("") }
    var isInspectingApk by remember { mutableStateOf(false) }
    var versionCodeStr by remember(latestCode) { mutableStateOf((latestCode + 1).toString()) }
    var versionName by remember(latestCode) { mutableStateOf("1.${latestCode + 1}.0") }
    var releaseNotes by remember { mutableStateOf("") }

    var isUploading by remember { mutableStateOf(false) }
    var uploadProgress by remember { mutableStateOf(0) }
    var uploadedBytes by remember { mutableStateOf(0L) }
    var totalUploadBytes by remember { mutableStateOf(0L) }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isInspectingApk = true
            scope.launch {
                val details = withContext(Dispatchers.IO) {
                    AdminApiClient.inspectPickedApkDetails(context, uri)
                }
                isInspectingApk = false
                if (!details.isValidZip) {
                    Toast.makeText(context, "يرجى اختيار ملف APK صالح (.apk)", Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (details.packageName.isNotBlank() && details.packageName != "com.almahala.netplay") {
                    Toast.makeText(
                        context,
                        "تنبيه: هذا الملف يخص حزمة (${details.packageName}) وليس التطبيق الرئيسي com.almahala.netplay",
                        Toast.LENGTH_LONG
                    ).show()
                }
                selectedApkUri = uri
                selectedFileName = details.fileName
                selectedFileSize = details.fileSize.coerceAtLeast(0L)
                selectedApkPkg = details.packageName
                if (details.versionCode > 0L) {
                    versionCodeStr = details.versionCode.toString()
                }
                if (details.versionName.isNotBlank()) {
                    versionName = details.versionName
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = primaryAccent)
                        Column {
                            Text(
                                text = "رفع ونشر تحديث جديد للتطبيق الرئيسي",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "سيظهر التحديث فوراً لجميع المستخدمين عند فتح التطبيق وفي الإشعارات والإعدادات",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = elevated,
                        border = BorderStroke(
                            1.dp,
                            if (selectedApkUri != null) primaryAccent else border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isUploading && !isInspectingApk) {
                                apkPickerLauncher.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudUpload,
                                contentDescription = null,
                                tint = primaryAccent,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        isInspectingApk -> "جاري قراءة بيانات ملف التحديث..."
                                        selectedApkUri != null -> selectedFileName
                                        else -> "اختر ملف التحديث (.apk) من جهازك"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        isInspectingApk -> "يرجى الانتظار لحظة لاستخراج رقم الإصدار"
                                        selectedApkUri != null -> {
                                            val pkgHint = if (selectedApkPkg.isNotBlank()) " • $selectedApkPkg" else ""
                                            "الحجم: ${formatByteSize(selectedFileSize)}$pkgHint • اضغط للتغيير"
                                        }
                                        else -> "يدعم ملفات APK بجميع الأحجام"
                                    },
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = versionName,
                            onValueChange = { if (!isUploading) versionName = it },
                            label = { Text("رقم الإصدار (مثال 1.7.0)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                            singleLine = true,
                            enabled = !isUploading,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = versionCodeStr,
                            onValueChange = { txt ->
                                if (!isUploading && txt.all { it.isDigit() }) versionCodeStr = txt
                            },
                            label = { Text("رقم البناء (Code)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            enabled = !isUploading,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedTextField(
                        value = releaseNotes,
                        onValueChange = { if (!isUploading) releaseNotes = it },
                        label = { Text("ما الجديد في هذا التحديث؟ (اختياري)", fontFamily = TajawalFontFamily) },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !isUploading,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (isUploading) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "جاري رفع ملف التحديث...",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = primaryAccent
                                )
                                Text(
                                    text = "$uploadProgress% (${formatByteSize(uploadedBytes)} / ${formatByteSize(totalUploadBytes)})",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted
                                )
                            }
                            LinearProgressIndicator(
                                progress = (uploadProgress / 100f).coerceIn(0f, 1f),
                                color = primaryAccent,
                                trackColor = elevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }

                    Button(
                        enabled = !isUploading && !isInspectingApk && selectedApkUri != null,
                        onClick = {
                            val uri = selectedApkUri ?: return@Button
                            val vCode = versionCodeStr.trim().toIntOrNull() ?: 0
                            if (vCode <= 0) {
                                Toast.makeText(context, "يرجى إدخال رقم بناء صحيح أكبر من 0", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (versionName.isBlank()) {
                                Toast.makeText(context, "يرجى إدخال رقم الإصدار", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isUploading = true
                            uploadProgress = 0
                            uploadedBytes = 0L
                            totalUploadBytes = selectedFileSize
                            AdminApiClient.uploadAndPublishAppUpdate(
                                context = context,
                                apkUri = uri,
                                fileName = selectedFileName.ifBlank { "almahala-v$versionName.apk" },
                                fileSize = selectedFileSize,
                                versionCode = vCode,
                                versionName = versionName.trim(),
                                releaseNotes = releaseNotes.trim(),
                                onProgress = { pct, sent, total ->
                                    uploadProgress = pct
                                    uploadedBytes = sent
                                    totalUploadBytes = total
                                }
                            ) { ok, _, err ->
                                isUploading = false
                                if (ok) {
                                    selectedApkUri = null
                                    selectedFileName = ""
                                    selectedFileSize = 0L
                                    selectedApkPkg = ""
                                    releaseNotes = ""
                                    Toast.makeText(context, "تم رفع ونشر التحديث لجميع المستخدمين بنجاح ✅", Toast.LENGTH_LONG).show()
                                    onRefresh()
                                } else {
                                    Toast.makeText(context, err ?: "فشل رفع التحديث", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color(0xFF042F2E)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isUploading) "جاري الرفع ($uploadProgress%)..." else "رفع ونشر التحديث الآن",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "النسخ المنشورة (${updates.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
        }

        if (updates.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "لم يتم نشر أي تحديثات بعد عبر لوحة الإدارة.",
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(updates, key = { it.id }) { upd ->
                val isLatest = updates.firstOrNull()?.id == upd.id
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, if (isLatest) primaryAccent.copy(alpha = 0.7f) else border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .fillMaxHeight()
                                .background(if (isLatest) primaryAccent else border)
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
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
                                    Text(
                                        text = "الإصدار v${upd.versionName} (Build ${upd.versionCode})",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    if (isLatest) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = primaryAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "الأحدث",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = primaryAccent,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        AdminApiClient.deleteAppUpdate(context, upd.id) { ok, err ->
                                            if (ok) {
                                                Toast.makeText(context, "تم حذف التحديث", Toast.LENGTH_SHORT).show()
                                                onRefresh()
                                            } else {
                                                Toast.makeText(context, err ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(17.dp))
                                }
                            }
                            if (upd.releaseNotes.isNotBlank()) {
                                Text(
                                    text = upd.releaseNotes,
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                            }
                            Text(
                                text = "${upd.fileName} • ${formatByteSize(upd.fileSize)} • ${formatTimestampArabic(upd.createdAt)}",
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
}

@Composable
private fun SystemSettingsTab(
    manager: AdminUser,
    stats: AdminStats?,
    activeProxy: AdminBrowserProxyItem?,
    vlessCount: Int,
    activeVless: AdminBrowserProxyItem?,
    isDark: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onOpenAppUpdates: () -> Unit,
    onOpenProxyManager: () -> Unit,
    onOpenV2RayManager: () -> Unit,
    onOpenPs1Games: () -> Unit,
    onRefresh: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ConsoleUserAvatar(manager, sizeDp = 52, isDark = isDark)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(manager.displayName, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, fontFamily = TajawalFontFamily, color = textPrimary)
                        Text(manager.email, fontSize = 13.sp, fontFamily = TajawalFontFamily, color = primaryAccent)
                        Text("المدير العام — تطبيق المحله ادمن المستقل", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
                    }
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = CommandGold)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("معلومات الخادم المرتبط", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    ServerHealthRow("نقطة الاتصال", AdminApiClient.getBaseUrl(context), true, textPrimary, textMuted)
                    val d1StatusText = if (stats?.d1Healthy != false) {
                        "تعمل بكفاءة"
                    } else if (stats?.r2Healthy != false) {
                        if (!stats?.d1Error.isNullOrBlank()) {
                            "درع R2 نشط (تجاوز حصة D1 مؤقتاً) — ${stats?.d1Error}"
                        } else {
                            "درع R2 نشط (مزامنة تلقائية مع D1 عند التجديد)"
                        }
                    } else if (!stats?.d1Error.isNullOrBlank()) {
                        "وضع الطوارئ KV — ${stats?.d1Error}"
                    } else {
                        "وضع الطوارئ KV (مزامنة تلقائية مع D1)"
                    }
                    ServerHealthRow("قاعدة بيانات D1", d1StatusText, stats?.d1Healthy != false, textPrimary, textMuted)
                    ServerHealthRow("مساحة التخزين R2", if (stats?.r2Healthy != false) "متصلة (درع الحماية نشط)" else "غير متصلة", stats?.r2Healthy != false, textPrimary, textMuted)
                    ServerHealthRow("ذاكرة الجلسات KV", if (stats?.kvHealthy != false) "متصلة" else "تجاوز الحصة اليومية مؤقتاً", stats?.kvHealthy != false, textPrimary, textMuted)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (isDark) Icons.Default.DarkMode else Icons.Default.LightMode, contentDescription = null, tint = primaryAccent)
                        Text("الوضع الداكن لمركز العمليات", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    }
                    Switch(checked = isDark, onCheckedChange = onToggleTheme)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, if (activeVless != null || vlessCount > 0) Color(0xFF06B6D4).copy(alpha = 0.7f) else border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenV2RayManager() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFF06B6D4))
                        Column {
                            Text("توراي (V2Ray / VLESS)", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text(
                                text = when {
                                    activeVless != null -> "نشط: ${activeVless.label.ifBlank { activeVless.sni.ifBlank { activeVless.host } }} • ${activeVless.host}:${activeVless.port}"
                                    vlessCount > 0 -> "$vlessCount عقدة مفعّلة — اضغط للإدارة والتشغيل"
                                    else -> "إضافة وتشغيل روابط vless:// مع دعم تعدد العقد والتبديل"
                                },
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (activeVless != null) Color(0xFF06B6D4) else textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFF06B6D4).copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = if (vlessCount > 0) "$vlessCount عقدة" else "VLESS",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF06B6D4),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, if (activeProxy != null) CommandCyan.copy(alpha = 0.65f) else border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenProxyManager() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = if (activeProxy != null) CommandCyan else primaryAccent)
                        Column {
                            Text("بروكسي متصفح M3U (نظام تيليجرام)", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text(
                                text = if (activeProxy != null) {
                                    "مفعل: ${activeProxy.type.uppercase()} • ${if (activeProxy.type == "vps") activeProxy.vpsUrl else "${activeProxy.host}:${activeProxy.port}"}"
                                } else {
                                    "إضافة وتفعيل بروكسي VLESS / SOCKS5 / HTTP / VPS للمتصفح"
                                },
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (activeProxy != null) CommandCyan else textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Icon(Icons.Default.Settings, contentDescription = null, tint = if (activeProxy != null) CommandCyan else primaryAccent)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenAppUpdates() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = primaryAccent)
                        Column {
                            Text("إدارة تحديثات التطبيق (رفع APK)", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text("إرسال نسخة محدثة للتطبيق الرئيسي مباشرة", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
                        }
                    }
                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = primaryAccent)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, CommandGold.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenPs1Games() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = CommandGold)
                        Column {
                            Text("إدارة ألعاب PS1 (إضافة ونشر الألعاب)", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                            Text("رفع الألعاب وأغلفتها لتظهر في منصة ألعاب التطبيق الرئيسي", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted)
                        }
                    }
                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = CommandGold)
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تحديث شامل", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = onSignOut,
                    colors = ButtonDefaults.buttonColors(containerColor = CommandRose, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("خروج", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ServiceDotPill(
    label: String,
    ok: Boolean,
    textPrimary: Color,
    elevated: Color,
    border: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = elevated,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (ok) CommandEmerald else CommandGold)
            )
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
        }
    }
}

@Composable
private fun ConsoleKpiBox(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    icon: ImageVector,
    panel: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = panel,
        border = BorderStroke(1.dp, border),
        modifier = modifier.clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textMuted)
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, fontFamily = TajawalFontFamily, color = textPrimary)
            Text(sub, fontSize = 10.sp, fontFamily = TajawalFontFamily, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StorageLegendItem(
    label: String,
    size: String,
    color: Color,
    textPrimary: Color,
    textMuted: Color
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Column {
            Text(size, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
            Text(label, fontSize = 10.sp, fontFamily = TajawalFontFamily, color = textMuted)
        }
    }
}

@Composable
private fun ConsoleUserAvatar(user: AdminUser, sizeDp: Int = 42, isDark: Boolean) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isDark) ConsoleElevatedDark else Color(0xFFE5E7EB))
            .border(1.5.dp, if (user.isOnline) CommandEmerald else (if (isDark) ConsoleBorderDark else ConsoleBorderLight), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (user.avatarUrl.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(user.avatarUrl).crossfade(true).build(),
                contentDescription = user.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = user.displayName.take(1).uppercase(),
                fontSize = (sizeDp / 2.4f).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = CommandEmerald
            )
        }
    }
}

@Composable
private fun ConsoleRoleBadge(label: String, role: String) {
    val color = when (role.lowercase()) {
        "admin" -> CommandGold
        "moderator" -> CommandCyan
        else -> Color(0xFF94A3B8)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ServerHealthRow(
    title: String,
    detail: String,
    healthy: Boolean,
    textPrimary: Color,
    textMuted: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
            Text(detail, fontSize = 11.sp, fontFamily = TajawalFontFamily, color = textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            imageVector = if (healthy) Icons.Default.CloudDone else Icons.Default.CloudOff,
            contentDescription = null,
            tint = if (healthy) CommandEmerald else CommandGold,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun AdminProxyManagerTab(
    proxies: List<AdminBrowserProxyItem>,
    initialFilter: String = "all", // "all" | "vless" | "classic"
    isDark: Boolean,
    onProxiesChanged: (List<AdminBrowserProxyItem>) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark
    val vlessAccent = Color(0xFF06B6D4)

    var activeFilter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var isBusy by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var selectedType by remember(initialFilter) { mutableStateOf(if (initialFilter == "vless") "vless" else "socks5") } // vless | socks5 | http | https | vps
    var hostInput by remember { mutableStateOf("") }
    var portInput by remember { mutableStateOf(if (initialFilter == "vless") "443" else "1080") }
    var usernameInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var vpsUrlInput by remember { mutableStateOf("") }
    var labelInput by remember { mutableStateOf("") }
    var quickLinkInput by remember { mutableStateOf("") }

    // VLESS-specific form state
    var vlessUuidInput by remember { mutableStateOf("") }
    var vlessNetworkInput by remember { mutableStateOf("ws") }
    var vlessSecurityInput by remember { mutableStateOf("tls") }
    var vlessSniInput by remember { mutableStateOf("") }
    var vlessWsHostInput by remember { mutableStateOf("") }
    var vlessWsPathInput by remember { mutableStateOf("/") }
    var vlessEncryptionInput by remember { mutableStateOf("none") }
    var vlessFlowInput by remember { mutableStateOf("") }
    var vlessFingerprintInput by remember { mutableStateOf("") }
    var vlessPublicKeyInput by remember { mutableStateOf("") }
    var vlessShortIdInput by remember { mutableStateOf("") }
    var vlessAlpnInput by remember { mutableStateOf("") }
    var showUuidInput by remember { mutableStateOf(false) }
    var revealedUuidIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var localTestStatusMap by remember { mutableStateOf<Map<String, Pair<Boolean, String>>>(emptyMap()) }
    var testingProxyId by remember { mutableStateOf<String?>(null) }

    val vlessPrefs = remember { context.getSharedPreferences(AdminVlessHelper.PRESET_IMPORT_PREF, Context.MODE_PRIVATE) }

    fun importPresetVlessIfNeeded(existingList: List<AdminBrowserProxyItem>) {
        val alreadyImported = vlessPrefs.getBoolean(AdminVlessHelper.KEY_PRESET_IMPORTED_V1, false)
        val hasPresetAlready = existingList.any {
            it.type == "vless" &&
                it.host == "104.18.26.180" &&
                it.port == 443 &&
                it.uuid.equals("0ecb6cfa-6f4a-44c1-8da5-5d81bfdffb49", ignoreCase = true)
        }
        if (hasPresetAlready) {
            if (!alreadyImported) vlessPrefs.edit().putBoolean(AdminVlessHelper.KEY_PRESET_IMPORTED_V1, true).apply()
            return
        }
        if (alreadyImported) return

        vlessPrefs.edit().putBoolean(AdminVlessHelper.KEY_PRESET_IMPORTED_V1, true).apply()
        AdminApiClient.saveBrowserProxy(
            context = context,
            type = "vless",
            host = "",
            port = 0,
            username = "",
            password = "",
            vpsUrl = "",
            label = "ahmed1986y",
            proxyLink = AdminVlessHelper.PRESET_VLESS_URI,
            activate = existingList.none { it.isActive },
            isEnabled = true
        ) { ok, list, err ->
            if (ok) {
                onProxiesChanged(list)
                Toast.makeText(context, "تمت إضافة عقدة توراي: ahmed1986y", Toast.LENGTH_SHORT).show()
            } else if (!err.isNullOrBlank()) {
                // Allow retry on next open if network failed
                vlessPrefs.edit().putBoolean(AdminVlessHelper.KEY_PRESET_IMPORTED_V1, false).apply()
            }
        }
    }

    var globalAppV2RayMode by remember { mutableStateOf(AdminApiClient.lastGlobalAppV2RayMode) }

    fun reloadList() {
        isBusy = true
        AdminApiClient.fetchBrowserProxies(context) { ok, list, _, err ->
            isBusy = false
            if (ok) {
                globalAppV2RayMode = AdminApiClient.lastGlobalAppV2RayMode
                onProxiesChanged(list)
                importPresetVlessIfNeeded(list)
            } else if (!err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        reloadList()
    }

    fun resetForm() {
        editingId = null
        selectedType = if (activeFilter == "vless") "vless" else "socks5"
        hostInput = ""
        portInput = if (selectedType == "vless") "443" else "1080"
        usernameInput = ""
        passwordInput = ""
        vpsUrlInput = ""
        labelInput = ""
        quickLinkInput = ""
        vlessUuidInput = ""
        vlessNetworkInput = "ws"
        vlessSecurityInput = "tls"
        vlessSniInput = ""
        vlessWsHostInput = ""
        vlessWsPathInput = "/"
        vlessEncryptionInput = "none"
        vlessFlowInput = ""
        vlessFingerprintInput = ""
        vlessPublicKeyInput = ""
        vlessShortIdInput = ""
        vlessAlpnInput = ""
    }

    fun parseQuickLinkToFields(rawLink: String): Boolean {
        val raw = rawLink.trim()
        if (raw.isEmpty()) return false
        return try {
            when {
                raw.startsWith("vless://", ignoreCase = true) -> {
                    val parsed = AdminVlessHelper.parseVlessUri(raw) ?: return false
                    selectedType = "vless"
                    vlessUuidInput = parsed.uuid
                    hostInput = parsed.host
                    portInput = parsed.port.toString()
                    vlessNetworkInput = parsed.network
                    vlessSecurityInput = parsed.security
                    vlessEncryptionInput = parsed.encryption
                    vlessSniInput = parsed.sni
                    vlessWsHostInput = parsed.wsHost
                    vlessWsPathInput = parsed.wsPath
                    vlessFlowInput = parsed.flow
                    vlessFingerprintInput = parsed.fingerprint
                    vlessPublicKeyInput = parsed.publicKey
                    vlessShortIdInput = parsed.shortId
                    vlessAlpnInput = parsed.alpn
                    labelInput = parsed.label
                    true
                }
                raw.startsWith("tg://", ignoreCase = true) ||
                    raw.contains("t.me/", ignoreCase = true) ||
                    raw.contains("telegram.me/", ignoreCase = true) -> {
                    val normalized = if (raw.startsWith("tg://", ignoreCase = true)) {
                        "https://t.me/" + raw.substringAfter("://")
                    } else raw
                    val uri = Uri.parse(normalized)
                    val secret = uri.getQueryParameter("secret").orEmpty().trim()
                    if (secret.isNotBlank() && !normalized.contains("/socks", ignoreCase = true)) {
                        Toast.makeText(
                            context,
                            "هذا رابط MTProto خاص بتطبيق تيليجرام فقط (لا يدعم متصفح الويب) — استخدم رابط vless:// أو SOCKS5 أو HTTP/HTTPS",
                            Toast.LENGTH_LONG
                        ).show()
                        return false
                    }
                    val s = uri.getQueryParameter("server").orEmpty().trim()
                    val p = uri.getQueryParameter("port").orEmpty().trim()
                    val u = uri.getQueryParameter("user").orEmpty().trim()
                    val pw = uri.getQueryParameter("pass").orEmpty().trim()
                    if (s.isNotBlank() && p.isNotBlank()) {
                        selectedType = "socks5"
                        hostInput = s
                        portInput = p
                        usernameInput = u
                        passwordInput = pw
                        if (labelInput.isBlank()) labelInput = "Telegram • $s"
                        true
                    } else false
                }
                raw.startsWith("socks5://", ignoreCase = true) ||
                    raw.startsWith("socks://", ignoreCase = true) ||
                    raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true) -> {
                    val uri = Uri.parse(raw)
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    val h = uri.host.orEmpty().trim()
                    val portNum = uri.port
                    if (selectedType == "vps" && (scheme == "http" || scheme == "https")) {
                        vpsUrlInput = raw.trimEnd('/')
                        true
                    } else if (portNum > 0 || scheme.startsWith("socks")) {
                        selectedType = when (scheme) {
                            "socks", "socks5" -> "socks5"
                            "https" -> "https"
                            else -> "http"
                        }
                        hostInput = h
                        portInput = (if (portNum > 0) portNum else if (selectedType == "https") 443 else if (selectedType == "http") 8080 else 1080).toString()
                        val userInfo = uri.userInfo.orEmpty()
                        if (userInfo.contains(":")) {
                            usernameInput = Uri.decode(userInfo.substringBefore(":"))
                            passwordInput = Uri.decode(userInfo.substringAfter(":"))
                        } else if (userInfo.isNotBlank()) {
                            usernameInput = Uri.decode(userInfo)
                        }
                        if (labelInput.isBlank() && h.isNotBlank()) labelInput = "${selectedType.uppercase()} • $h"
                        h.isNotBlank()
                    } else if (scheme == "http" || scheme == "https") {
                        selectedType = "vps"
                        vpsUrlInput = raw.trimEnd('/')
                        if (labelInput.isBlank() && h.isNotBlank()) labelInput = h
                        true
                    } else false
                }
                raw.contains(":") -> {
                    val parts = raw.split(":").map { it.trim() }
                    if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].toIntOrNull() != null) {
                        selectedType = "socks5"
                        hostInput = parts[0]
                        portInput = parts[1]
                        if (parts.size >= 3) usernameInput = parts[2]
                        if (parts.size >= 4) passwordInput = parts[3]
                        if (labelInput.isBlank()) labelInput = "SOCKS5 • ${parts[0]}"
                        true
                    } else false
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    val activeProxy = proxies.firstOrNull { it.isActive }
    val vlessOnlyCount = proxies.count { it.type == "vless" }
    val classicOnlyCount = proxies.count { it.type != "vless" }
    val filteredProxies = remember(proxies, activeFilter) {
        when (activeFilter) {
            "vless" -> proxies.filter { it.type == "vless" }
            "classic" -> proxies.filter { it.type != "vless" }
            else -> proxies
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "رجوع", tint = primaryAccent)
                    }
                    Column {
                        Text(
                            text = if (activeFilter == "vless") "إدارة توراي (V2Ray / VLESS)" else "البروكسي وتوراي (V2Ray)",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "يرتبط مباشرة بزر توراي والدرع في متصفح غرفة M3U",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
                IconButton(onClick = { reloadList() }, enabled = !isBusy) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = primaryAccent)
                }
            }
        }

        // Section Filter Tabs: All / توراي (VLESS) / البروكسي التقليدي
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    Triple("all", "الكل (${proxies.size})", primaryAccent),
                    Triple("vless", "توراي ($vlessOnlyCount)", vlessAccent),
                    Triple("classic", "بروكسي ($classicOnlyCount)", CommandCyan)
                ).forEach { (key, title, accent) ->
                    val sel = activeFilter == key
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) accent.copy(alpha = 0.18f) else panel,
                        border = BorderStroke(1.dp, if (sel) accent else border),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                activeFilter = key
                                if (key == "vless" && editingId == null) {
                                    selectedType = "vless"
                                    if (portInput == "1080" || portInput == "8080") portInput = "443"
                                }
                            }
                    ) {
                        Text(
                            text = title,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                            fontFamily = TajawalFontFamily,
                            color = if (sel) accent else textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp)
                        )
                    }
                }
            }
        }

        // Master Active Toggle Card
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(
                    1.dp,
                    when {
                        activeProxy?.type == "vless" -> vlessAccent.copy(alpha = 0.7f)
                        activeProxy != null -> primaryAccent.copy(alpha = 0.6f)
                        else -> border
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (activeProxy?.type == "vless") Icons.Default.Bolt else Icons.Default.Shield,
                            contentDescription = null,
                            tint = when {
                                activeProxy?.type == "vless" -> vlessAccent
                                activeProxy != null -> primaryAccent
                                else -> textMuted
                            }
                        )
                        Column {
                            Text(
                                text = "النفق النشط لمتصفح M3U",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = if (activeProxy != null) {
                                    when (activeProxy.type) {
                                        "vps" -> "VPS • ${activeProxy.vpsUrl}"
                                        "vless" -> "VLESS • ${activeProxy.label.ifBlank { activeProxy.sni.ifBlank { activeProxy.host } }} (${activeProxy.host}:${activeProxy.port})"
                                        else -> "${activeProxy.type.uppercase()} • ${activeProxy.host}:${activeProxy.port}"
                                    }
                                } else {
                                    "متوقف — اختر أو فعّل عقدة توراي أو بروكسي بالأسفل"
                                },
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (activeProxy?.type == "vless") vlessAccent else if (activeProxy != null) primaryAccent else textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Switch(
                        checked = activeProxy != null,
                        enabled = !isBusy && proxies.any { it.isEnabled },
                        onCheckedChange = { wantOn ->
                            val targetId = if (wantOn) {
                                (proxies.firstOrNull { it.isEnabled && (activeFilter != "vless" || it.type == "vless") }
                                    ?: proxies.firstOrNull { it.isEnabled })?.id.orEmpty()
                            } else {
                                activeProxy?.id.orEmpty()
                            }
                            if (targetId.isBlank()) {
                                Toast.makeText(context, "أضف أو فعّل عقدة أولاً", Toast.LENGTH_SHORT).show()
                                return@Switch
                            }
                            isBusy = true
                            AdminApiClient.activateBrowserProxy(context, targetId, wantOn) { ok, list, err ->
                                isBusy = false
                                if (ok) {
                                    onProxiesChanged(list)
                                    Toast.makeText(context, if (wantOn) "تم تفعيل النفق للمتصفح" else "تم إيقاف النفق", Toast.LENGTH_SHORT).show()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                }
            }
        }

        // Global App-Wide V2Ray Mode Switch Card (for local Iraqi 4G+ networks)
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(
                    1.dp,
                    if (globalAppV2RayMode) Color(0xFF10B981).copy(alpha = 0.75f) else border
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (globalAppV2RayMode) Color(0xFF10B981).copy(alpha = 0.16f)
                                    else Color(0xFF64748B).copy(alpha = 0.12f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = null,
                                tint = if (globalAppV2RayMode) Color(0xFF10B981) else textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "تفعيل توراي لكامل التطبيق (لجميع المستخدمين)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = if (globalAppV2RayMode) {
                                    "مفعّل — يمرّر التطبيق الرئيسي بالكامل عبر الخادم النشط (يدعم شبكات 4G+)"
                                } else {
                                    "متوقف — يعمل فقط داخل غرفة M3U أو عند تفعيله من إعدادات المستخدم"
                                },
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (globalAppV2RayMode) Color(0xFF10B981) else textMuted
                            )
                        }
                    }
                    Switch(
                        checked = globalAppV2RayMode,
                        enabled = !isBusy,
                        onCheckedChange = { wantGlobal ->
                            isBusy = true
                            AdminApiClient.setGlobalAppV2RayMode(context, wantGlobal) { ok, nextMode, list, err ->
                                isBusy = false
                                if (ok) {
                                    globalAppV2RayMode = nextMode
                                    if (list.isNotEmpty()) onProxiesChanged(list)
                                    Toast.makeText(
                                        context,
                                        if (nextMode) "تم تفعيل توراي لكامل التطبيق لجميع المستخدمين" else "تم إيقاف الوضع العام للتطبيق",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                }
            }
        }

        // Quick Paste Card (vless:// / tg://socks / socks5:// / http:// / https://)
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, vlessAccent.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Link, contentDescription = null, tint = vlessAccent, modifier = Modifier.size(18.dp))
                        Text(
                            text = "لصق سريع (vless:// توراي / تيليجرام / SOCKS5 / HTTP)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = quickLinkInput,
                            onValueChange = { quickLinkInput = it },
                            placeholder = {
                                Text("vless://uuid@ip:443?type=ws&security=tls&sni=...#name", fontSize = 11.sp)
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    // Instant preview badge if valid vless:// pasted
                    val liveVlessPreview = remember(quickLinkInput) { AdminVlessHelper.parseVlessUri(quickLinkInput) }
                    if (liveVlessPreview != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = vlessAccent.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, vlessAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "تم التعرف على عقدة توراي: ${liveVlessPreview.label}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = vlessAccent
                                )
                                Text(
                                    text = "${liveVlessPreview.network.uppercase()} • ${liveVlessPreview.security.uppercase()} • ${liveVlessPreview.host}:${liveVlessPreview.port} • SNI: ${liveVlessPreview.sni.ifBlank { "-" }}",
                                    fontSize = 10.5.sp,
                                    color = textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Path: ${liveVlessPreview.wsPath} • UUID: ${AdminVlessHelper.maskUuid(liveVlessPreview.uuid)}",
                                    fontSize = 10.sp,
                                    color = textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val parsedOk = parseQuickLinkToFields(quickLinkInput)
                                if (parsedOk) {
                                    Toast.makeText(context, "تم استخراج البيانات في النموذج بنجاح", Toast.LENGTH_SHORT).show()
                                } else if (!quickLinkInput.contains("secret=", ignoreCase = true)) {
                                    Toast.makeText(context, "صيغة الرابط غير معروفة أو ناقصة", Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = quickLinkInput.isNotBlank() && !isBusy,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("تحليل للحقول", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                isBusy = true
                                AdminApiClient.saveBrowserProxy(
                                    context = context,
                                    type = "auto",
                                    host = "",
                                    port = 0,
                                    username = "",
                                    password = "",
                                    vpsUrl = "",
                                    label = labelInput.trim(),
                                    proxyLink = quickLinkInput.trim(),
                                    activate = true,
                                    isEnabled = true
                                ) { ok, list, err ->
                                    isBusy = false
                                    if (ok) {
                                        onProxiesChanged(list)
                                        quickLinkInput = ""
                                        Toast.makeText(context, "تمت إضافة العقدة وتفعيلها", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, err ?: "فشل حفظ الرابط", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            enabled = quickLinkInput.isNotBlank() && !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = vlessAccent, contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("إضافة وتفعيل", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Manual Add / Edit Form (VLESS / SOCKS5 / HTTP / HTTPS / VPS)
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = panel,
                border = BorderStroke(1.dp, (if (selectedType == "vless") vlessAccent else primaryAccent).copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                if (selectedType == "vless") Icons.Default.Bolt else Icons.Default.Add,
                                contentDescription = null,
                                tint = if (selectedType == "vless") vlessAccent else primaryAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when {
                                    editingId != null && selectedType == "vless" -> "تعديل عقدة توراي (VLESS)"
                                    editingId != null -> "تعديل البروكسي"
                                    selectedType == "vless" -> "إضافة عقدة توراي جديدة (VLESS)"
                                    else -> "إضافة بروكسي جديد"
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                        }
                        if (editingId != null) {
                            TextButton(onClick = { resetForm() }) {
                                Text("إلغاء التعديل", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = CommandRose)
                            }
                        }
                    }

                    // Protocol Selection Chips (VLESS / SOCKS5 / HTTP / HTTPS / VPS)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        listOf("vless" to "VLESS", "socks5" to "SOCKS5", "http" to "HTTP", "https" to "HTTPS", "vps" to "VPS").forEach { (protoKey, protoLabel) ->
                            val isSel = selectedType == protoKey
                            val chipAccent = if (protoKey == "vless") vlessAccent else primaryAccent
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSel) chipAccent.copy(alpha = 0.2f) else elevated,
                                border = BorderStroke(1.dp, if (isSel) chipAccent else border),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        selectedType = protoKey
                                        if (protoKey == "vless" || protoKey == "https") {
                                            if (portInput == "1080" || portInput == "8080") portInput = "443"
                                        } else if (protoKey == "http" && (portInput == "1080" || portInput == "443")) {
                                            portInput = "8080"
                                        } else if (protoKey == "socks5" && (portInput == "8080" || portInput == "443")) {
                                            portInput = "1080"
                                        }
                                    }
                            ) {
                                Text(
                                    text = protoLabel,
                                    fontSize = 10.sp,
                                    fontWeight = if (isSel) FontWeight.ExtraBold else FontWeight.Medium,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isSel) chipAccent else textMuted,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    when (selectedType) {
                        "vless" -> {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                OutlinedTextField(
                                    value = vlessUuidInput,
                                    onValueChange = { vlessUuidInput = it.trim() },
                                    label = { Text("UUID", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                    visualTransformation = if (showUuidInput) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showUuidInput = !showUuidInput }) {
                                            Icon(
                                                imageVector = if (showUuidInput) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = hostInput,
                                        onValueChange = { hostInput = it.trim() },
                                        label = { Text("الخادم (Address/IP)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(2.2f)
                                    )
                                    OutlinedTextField(
                                        value = portInput,
                                        onValueChange = { txt -> if (txt.all { it.isDigit() } && txt.length <= 5) portInput = txt },
                                        label = { Text("المنفذ", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = vlessNetworkInput,
                                        onValueChange = { vlessNetworkInput = it.trim().lowercase() },
                                        label = { Text("النقل (ws/tcp/grpc)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = vlessSecurityInput,
                                        onValueChange = { vlessSecurityInput = it.trim().lowercase() },
                                        label = { Text("الأمان (tls/reality)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = vlessSniInput,
                                        onValueChange = { vlessSniInput = it.trim() },
                                        label = { Text("SNI", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = vlessWsHostInput,
                                        onValueChange = { vlessWsHostInput = it.trim() },
                                        label = { Text("Host Header", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = vlessWsPathInput,
                                        onValueChange = { vlessWsPathInput = it.trim() },
                                        label = { Text("Path (/...)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1.8f)
                                    )
                                    OutlinedTextField(
                                        value = vlessEncryptionInput,
                                        onValueChange = { vlessEncryptionInput = it.trim() },
                                        label = { Text("Encryption", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        "vps" -> {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                OutlinedTextField(
                                    value = vpsUrlInput,
                                    onValueChange = { vpsUrlInput = it },
                                    label = { Text("رابط خادم VPS (https://proxy.example.com)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        else -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    OutlinedTextField(
                                        value = hostInput,
                                        onValueChange = { hostInput = it },
                                        label = { Text("الخادم (Server / IP)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(2.2f)
                                    )
                                    OutlinedTextField(
                                        value = portInput,
                                        onValueChange = { txt -> if (txt.all { it.isDigit() } && txt.length <= 5) portInput = txt },
                                        label = { Text("المنفذ (Port)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    OutlinedTextField(
                                        value = usernameInput,
                                        onValueChange = { usernameInput = it },
                                        label = { Text("اسم المستخدم (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = passwordInput,
                                        onValueChange = { passwordInput = it },
                                        label = { Text("كلمة المرور (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showPassword = !showPassword }) {
                                                Icon(
                                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text(if (selectedType == "vless") "اسم العقدة (مثال: ahmed1986y)" else "اسم البروكسي التعريفي (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            val parsedPort = portInput.trim().toIntOrNull() ?: 0
                            if (selectedType == "vless") {
                                if (!AdminVlessHelper.isValidUuid(vlessUuidInput)) {
                                    Toast.makeText(context, "تأكد من إدخال UUID صحيح", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                if (hostInput.isBlank() || parsedPort !in 1..65535) {
                                    Toast.makeText(context, "تأكد من إدخال الخادم ورقم المنفذ الصحيح (1-65535)", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                            } else if (selectedType == "vps" && vpsUrlInput.isBlank()) {
                                Toast.makeText(context, "أدخل رابط خادم VPS", Toast.LENGTH_SHORT).show()
                                return@Button
                            } else if (selectedType != "vps" && (hostInput.isBlank() || parsedPort !in 1..65535)) {
                                Toast.makeText(context, "تأكد من إدخال الخادم ورقم المنفذ الصحيح (1-65535)", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isBusy = true
                            AdminApiClient.saveBrowserProxy(
                                context = context,
                                id = editingId,
                                type = selectedType,
                                host = hostInput.trim(),
                                port = parsedPort,
                                username = usernameInput.trim(),
                                password = passwordInput,
                                vpsUrl = vpsUrlInput.trim(),
                                label = labelInput.trim(),
                                activate = true,
                                uuid = vlessUuidInput.trim(),
                                network = vlessNetworkInput.trim().ifBlank { "ws" },
                                security = vlessSecurityInput.trim().ifBlank { "tls" },
                                sni = vlessSniInput.trim(),
                                wsHost = vlessWsHostInput.trim().ifBlank { vlessSniInput.trim() },
                                wsPath = vlessWsPathInput.trim().ifBlank { "/" },
                                encryption = vlessEncryptionInput.trim().ifBlank { "none" },
                                flow = vlessFlowInput.trim(),
                                fingerprint = vlessFingerprintInput.trim(),
                                publicKey = vlessPublicKeyInput.trim(),
                                shortId = vlessShortIdInput.trim(),
                                alpn = vlessAlpnInput.trim(),
                                isEnabled = true
                            ) { ok, list, err ->
                                isBusy = false
                                if (ok) {
                                    onProxiesChanged(list)
                                    resetForm()
                                    Toast.makeText(context, if (selectedType == "vless") "تم حفظ عقدة توراي وتفعيلها" else "تم حفظ البروكسي وتفعيله", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, err ?: "فشل الحفظ", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedType == "vless") vlessAccent else primaryAccent,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text(
                            text = when {
                                editingId != null -> "حفظ التعديلات وتفعيل"
                                selectedType == "vless" -> "حفظ وتفعيل عقدة توراي"
                                else -> "حفظ وتفعيل البروكسي"
                            },
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        // Saved Nodes / Proxies List Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (activeFilter) {
                        "vless" -> "عقد توراي المحفوظة (${filteredProxies.size})"
                        "classic" -> "البروكسيات التقليدية (${filteredProxies.size})"
                        else -> "قائمة البروكسيات وعقد توراي (${filteredProxies.size})"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
                if (activeFilter != "classic" && proxies.none { it.type == "vless" && it.uuid.equals("0ecb6cfa-6f4a-44c1-8da5-5d81bfdffb49", ignoreCase = true) }) {
                    TextButton(
                        onClick = {
                            isBusy = true
                            AdminApiClient.saveBrowserProxy(
                                context = context,
                                type = "vless",
                                host = "",
                                port = 0,
                                username = "",
                                password = "",
                                vpsUrl = "",
                                label = "ahmed1986y",
                                proxyLink = AdminVlessHelper.PRESET_VLESS_URI,
                                activate = true,
                                isEnabled = true
                            ) { ok, list, err ->
                                isBusy = false
                                if (ok) {
                                    onProxiesChanged(list)
                                    Toast.makeText(context, "تمت استعادة عقدة ahmed1986y", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, err ?: "فشل الاستيراد", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !isBusy
                    ) {
                        Text("إضافة ahmed1986y", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = vlessAccent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (filteredProxies.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            if (activeFilter == "vless") Icons.Default.Bolt else Icons.Default.Public,
                            contentDescription = null,
                            tint = textMuted,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            if (activeFilter == "vless") "لا توجد عقد توراي مضافة بعد" else "لا توجد بروكسيات مضافة بعد",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            "الصق رابط vless:// أو SOCKS5 أو HTTP بالأعلى ليعمل فوراً في متصفح غرفة M3U",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
            }
        } else {
            items(filteredProxies, key = { it.id }) { px ->
                val isVless = px.type == "vless"
                val cardAccent = if (isVless) vlessAccent else if (px.type == "vps") CommandCyan else primaryAccent
                val localCheck = localTestStatusMap[px.id]
                val isTestingThis = testingProxyId == px.id
                val isUuidShown = revealedUuidIds.contains(px.id)

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        px.isActive -> cardAccent.copy(alpha = 0.10f)
                        !px.isEnabled -> panel.copy(alpha = 0.65f)
                        else -> panel
                    },
                    border = BorderStroke(1.dp, if (px.isActive) cardAccent else if (!px.isEnabled) border.copy(alpha = 0.5f) else border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isBusy) return@clickable
                            if (!px.isEnabled) {
                                Toast.makeText(context, "فعّل مفتاح التشغيل للعقدة أولاً", Toast.LENGTH_SHORT).show()
                                return@clickable
                            }
                            isBusy = true
                            AdminApiClient.activateBrowserProxy(context, px.id, !px.isActive) { ok, list, err ->
                                isBusy = false
                                if (ok) {
                                    onProxiesChanged(list)
                                    Toast.makeText(
                                        context,
                                        if (!px.isActive) "تم تفعيل: ${px.label}" else "تم إيقاف النفق",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (px.isActive) Icons.Default.CheckCircle else if (isVless) Icons.Default.Bolt else Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (px.isActive) cardAccent else if (px.isEnabled) textMuted else textMuted.copy(alpha = 0.35f),
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = cardAccent.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = if (isVless) {
                                                    "VLESS • ${(px.network.ifBlank { "ws" }).uppercase()} • ${(px.security.ifBlank { "tls" }).uppercase()}"
                                                } else px.type.uppercase(),
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = cardAccent,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = px.label.ifBlank { "${px.host}:${px.port}" },
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = if (px.isEnabled) textPrimary else textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = when {
                                            px.type == "vps" -> px.vpsUrl
                                            isVless -> "${px.host}:${px.port}" + (if (px.sni.isNotBlank()) " • SNI: ${px.sni}" else "")
                                            else -> "${px.host}:${px.port}" + if (px.username.isNotBlank()) " • ${px.username}" else ""
                                        },
                                        fontSize = 11.sp,
                                        color = textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isVless) {
                                        if (px.wsHost.isNotBlank() || px.wsPath.isNotBlank()) {
                                            Text(
                                                text = "Host: ${px.wsHost.ifBlank { "-" }} • Path: ${px.wsPath.ifBlank { "/" }}",
                                                fontSize = 10.sp,
                                                color = textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = "UUID: ${if (isUuidShown) px.uuid else AdminVlessHelper.maskUuid(px.uuid)}",
                                                fontSize = 10.sp,
                                                color = textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Icon(
                                                imageVector = if (isUuidShown) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = "إظهار/إخفاء UUID",
                                                tint = textMuted,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable {
                                                        revealedUuidIds = if (isUuidShown) revealedUuidIds - px.id else revealedUuidIds + px.id
                                                    }
                                            )
                                        }
                                    }
                                }
                            }
                            // Per-node independent ON/OFF switch
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Switch(
                                    checked = px.isEnabled,
                                    enabled = !isBusy,
                                    onCheckedChange = { nextEnabled ->
                                        isBusy = true
                                        AdminApiClient.toggleBrowserProxyEnabled(context, px.id, nextEnabled) { ok, list, err ->
                                            isBusy = false
                                            if (ok) {
                                                onProxiesChanged(list)
                                                Toast.makeText(
                                                    context,
                                                    if (nextEnabled) "تم تشغيل العقدة" else "تم إطفاء العقدة",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } else if (!err.isNullOrBlank()) {
                                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                )
                                Text(
                                    text = if (px.isActive) "نشط" else if (px.isEnabled) "جاهز" else "متوقف",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (px.isActive) cardAccent else if (px.isEnabled) primaryAccent else CommandRose
                                )
                            }
                        }

                        val statusLabel = when {
                            isTestingThis -> "جاري قياس سرعة الاتصال..."
                            localCheck != null -> localCheck.second
                            px.lastCheckOk == true -> "متاح (${px.lastLatencyMs} ms)"
                            px.lastCheckOk == false -> "غير مستجيب"
                            else -> "اضغط فحص لاختبار الاتصال الحقيقي"
                        }
                        val statusColor = when {
                            isTestingThis -> CommandCyan
                            localCheck != null -> if (localCheck.first) primaryAccent else CommandRose
                            px.lastCheckOk == true -> primaryAccent
                            px.lastCheckOk == false -> CommandRose
                            else -> textMuted
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusLabel,
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = {
                                        testingProxyId = px.id
                                        scope.launch(Dispatchers.IO) {
                                            if (px.type == "vps") {
                                                withContext(Dispatchers.Main) {
                                                    AdminApiClient.testBrowserProxy(context, px.id) { _, ok, lat, detail, list ->
                                                        testingProxyId = null
                                                        if (list.isNotEmpty()) onProxiesChanged(list)
                                                        localTestStatusMap = localTestStatusMap + (px.id to (ok to (if (ok) "متاح ويمرر الويب ($lat ms)" else detail)))
                                                    }
                                                }
                                                return@launch
                                            }
                                            val tunnelRes = if (isVless) {
                                                AdminVlessHelper.probeVlessNodeEndToEnd(px)
                                            } else {
                                                probeAdminProxyEndToEnd(
                                                    type = px.type,
                                                    proxyHost = px.host,
                                                    proxyPort = px.port,
                                                    username = px.username,
                                                    password = px.password
                                                )
                                            }
                                            withContext(Dispatchers.Main) {
                                                testingProxyId = null
                                                localTestStatusMap = localTestStatusMap + (px.id to tunnelRes)
                                            }
                                        }
                                    },
                                    enabled = !isTestingThis,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(14.dp), tint = CommandCyan)
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("فحص", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = CommandCyan)
                                }

                                if (isVless) {
                                    IconButton(
                                        onClick = {
                                            val link = AdminVlessHelper.buildVlessUri(px)
                                            AdminVlessHelper.copyText(context, "VLESS URI", link, "تم نسخ رابط توراي")
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ رابط توراي", tint = textMuted, modifier = Modifier.size(15.dp))
                                    }
                                    IconButton(
                                        onClick = { AdminVlessHelper.openInExternalV2RayApp(context, px) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.OpenInNew, contentDescription = "فتح في تطبيق توراي", tint = vlessAccent, modifier = Modifier.size(15.dp))
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        editingId = px.id
                                        selectedType = px.type
                                        hostInput = px.host
                                        portInput = px.port.toString()
                                        usernameInput = px.username
                                        passwordInput = px.password
                                        vpsUrlInput = px.vpsUrl
                                        labelInput = px.label
                                        vlessUuidInput = px.uuid
                                        vlessNetworkInput = px.network.ifBlank { "ws" }
                                        vlessSecurityInput = px.security.ifBlank { "tls" }
                                        vlessSniInput = px.sni
                                        vlessWsHostInput = px.wsHost
                                        vlessWsPathInput = px.wsPath.ifBlank { "/" }
                                        vlessEncryptionInput = px.encryption.ifBlank { "none" }
                                        vlessFlowInput = px.flow
                                        vlessFingerprintInput = px.fingerprint
                                        vlessPublicKeyInput = px.publicKey
                                        vlessShortIdInput = px.shortId
                                        vlessAlpnInput = px.alpn
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "تعديل", tint = textMuted, modifier = Modifier.size(15.dp))
                                }

                                IconButton(
                                    onClick = {
                                        isBusy = true
                                        AdminApiClient.deleteBrowserProxy(context, px.id) { ok, list, err ->
                                            isBusy = false
                                            if (ok) {
                                                onProxiesChanged(list)
                                                if (editingId == px.id) resetForm()
                                                Toast.makeText(context, "تم حذف العقدة", Toast.LENGTH_SHORT).show()
                                            } else if (!err.isNullOrBlank()) {
                                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CommandRose, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun probeAdminProxyEndToEnd(
    type: String,
    proxyHost: String,
    proxyPort: Int,
    username: String,
    password: String
): Pair<Boolean, String> {
    val cleanHost = proxyHost.trim()
    if (cleanHost.isEmpty() || proxyPort !in 1..65535) {
        return false to "بيانات المضيف أو المنفذ غير صالحة"
    }
    val targetHost = "www.google.com"
    val targetPort = 443
    val startMs = System.currentTimeMillis()
    var rawSocket: java.net.Socket? = null
    var tlsSocket: javax.net.ssl.SSLSocket? = null

    try {
        val baseSock = java.net.Socket()
        baseSock.connect(java.net.InetSocketAddress(cleanHost, proxyPort), 4000)
        baseSock.soTimeout = 6000
        rawSocket = baseSock

        val tunnelBaseSocket: java.net.Socket = if (type.equals("socks5", ignoreCase = true)) {
            val out = baseSock.getOutputStream()
            val inp = java.io.DataInputStream(baseSock.getInputStream())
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
                return false to "الخادم لا يدعم SOCKS5"
            }
            if (method == 0x02) {
                val uBytes = username.toByteArray(Charsets.UTF_8)
                val pBytes = password.toByteArray(Charsets.UTF_8)
                if (uBytes.isEmpty() || uBytes.size > 255 || pBytes.size > 255) {
                    return false to "بيانات الدخول غير صالحة"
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
                    return false to "اسم المستخدم أو كلمة المرور غير صحيحة"
                }
            } else if (method == 0xFF) {
                return false to "البروكسي يطلب مصادقة (اسم مستخدم وكلمة مرور)"
            } else if (method != 0x00) {
                return false to "طريقة مصادقة SOCKS5 غير مدعومة"
            }

            // Use ATYP=0x03 DOMAINNAME for remote DNS (socks5h)
            val hBytes = targetHost.toByteArray(Charsets.UTF_8)
            val req = ByteArray(7 + hBytes.size)
            req[0] = 0x05
            req[1] = 0x01
            req[2] = 0x00
            req[3] = 0x03
            req[4] = hBytes.size.toByte()
            System.arraycopy(hBytes, 0, req, 5, hBytes.size)
            req[5 + hBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            req[6 + hBytes.size] = (targetPort and 0xFF).toByte()
            out.write(req)
            out.flush()

            val rVer = inp.readUnsignedByte()
            val rRep = inp.readUnsignedByte()
            inp.readUnsignedByte() // RSV
            val rAtyp = inp.readUnsignedByte()
            if (rVer != 0x05) {
                return false to "استجابة SOCKS5 غير صالحة"
            }
            if (rRep != 0x00) {
                val reason = when (rRep) {
                    0x02 -> "محظور: قد يكون مخصصاً لتيليجرام فقط"
                    0x03 -> "الشبكة غير متاحة عبر البروكسي"
                    0x04 -> "فشل الوصول للإنترنت عبر البروكسي (DNS/Host)"
                    0x05 -> "رفض البروكسي منفذ الويب 443 (مخصص لتيليجرام؟)"
                    0x06 -> "انتهت مهلة البروكسي"
                    else -> "رفض الاتصال (SOCKS5: $rRep)"
                }
                return false to reason
            }
            when (rAtyp) {
                0x01 -> inp.readFully(ByteArray(4))
                0x03 -> inp.readFully(ByteArray(inp.readUnsignedByte()))
                0x04 -> inp.readFully(ByteArray(16))
            }
            inp.readFully(ByteArray(2))
            baseSock
        } else {
            val proxyConn: java.net.Socket = if (type.equals("https", ignoreCase = true)) {
                val sslFactory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
                (sslFactory.createSocket(baseSock, cleanHost, proxyPort, true) as javax.net.ssl.SSLSocket).also {
                    it.soTimeout = 6000
                    it.startHandshake()
                    rawSocket = it
                }
            } else {
                baseSock
            }

            val connectReq = buildString {
                append("CONNECT $targetHost:$targetPort HTTP/1.1\r\n")
                append("Host: $targetHost:$targetPort\r\n")
                if (username.isNotBlank()) {
                    val token = android.util.Base64.encodeToString(
                        "$username:$password".toByteArray(Charsets.UTF_8),
                        android.util.Base64.NO_WRAP
                    )
                    append("Proxy-Authorization: Basic $token\r\n")
                }
                append("Connection: keep-alive\r\n\r\n")
            }
            val pOut = proxyConn.getOutputStream()
            pOut.write(connectReq.toByteArray(Charsets.ISO_8859_1))
            pOut.flush()

            val statusLine = readHttpAsciiLine(proxyConn.getInputStream())
            // Consume remaining headers until blank line
            while (true) {
                val h = readHttpAsciiLine(proxyConn.getInputStream())
                if (h.isEmpty()) break
            }
            if (statusLine.contains(" 407")) {
                return false to "البروكسي يطلب اسم مستخدم وكلمة مرور صحيحة (407)"
            }
            if (!statusLine.contains(" 200")) {
                return false to "رفض البروكسي نفق الويب (${statusLine.take(40).ifBlank { "بدون استجابة" }})"
            }
            proxyConn
        }

        // Layer TLS to www.google.com:443 and verify real HTTPS forwarding
        val targetSslFactory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
        val wrappedTls = targetSslFactory.createSocket(tunnelBaseSocket, targetHost, targetPort, true) as javax.net.ssl.SSLSocket
        tlsSocket = wrappedTls
        wrappedTls.soTimeout = 6000
        wrappedTls.startHandshake()

        val httpGet = "GET /generate_204 HTTP/1.1\r\nHost: $targetHost\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
        val wOut = wrappedTls.getOutputStream()
        wOut.write(httpGet.toByteArray(Charsets.ISO_8859_1))
        wOut.flush()

        val respLine = readHttpAsciiLine(wrappedTls.getInputStream())
        val code = Regex("""\s(\d{3})(?:\s|$)""").find(respLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        return if (code == 204 || (code != null && code in 200..399)) {
            true to "متاح ويمرر الويب ($elapsedMs ms)"
        } else {
            false to "البروكسي لا يمرر تصفح الويب (${respLine.take(40).ifBlank { "بدون رد" }})"
        }
    } catch (e: java.net.SocketTimeoutException) {
        return false to "انتهت مهلة الاتصال — البروكسي بطيء أو لا يمرر الويب"
    } catch (e: java.net.ConnectException) {
        return false to "تعذر الاتصال بمنفذ البروكسي (${e.message ?: "مرفوض"})"
    } catch (e: javax.net.ssl.SSLException) {
        return false to "فشل التحقق الآمن عبر البروكسي (قد يحجب HTTPS)"
    } catch (e: Throwable) {
        return false to "فشل فحص البروكسي (${e.message?.take(55) ?: "خطأ غير معروف"})"
    } finally {
        runCatching { tlsSocket?.close() }
        runCatching { rawSocket?.close() }
    }
}

private fun readHttpAsciiLine(input: java.io.InputStream): String {
    val buf = StringBuilder()
    var prev = -1
    while (buf.length < 4096) {
        val b = input.read()
        if (b == -1) break
        if (b == '\n'.code) {
            if (prev == '\r'.code && buf.isNotEmpty()) {
                buf.setLength(buf.length - 1)
            }
            break
        }
        buf.append(b.toChar())
        prev = b
    }
    return buf.toString()
}

