package com.almahala.admin.ui.compose

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import com.almahala.admin.model.AdminCallActivity
import com.almahala.admin.model.AdminStats
import com.almahala.admin.model.AdminUser
import com.almahala.admin.model.LiveRoomItem
import com.almahala.admin.model.R2MediaFile
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient

@Composable
fun AdminDashboardRoot(
    currentManager: AdminUser,
    isDark: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current

    var selectedTab by remember { mutableStateOf(0) } // 0: الإحصائيات, 1: الحسابات, 2: الإشعارات, 3: الغرف والملفات, 4: النظام
    var isRefreshing by remember { mutableStateOf(false) }

    var stats by remember { mutableStateOf<AdminStats?>(null) }
    var recentUsers by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    var allUsers by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    var broadcasts by remember { mutableStateOf<List<AdminBroadcast>>(emptyList()) }
    var mediaFiles by remember { mutableStateOf<List<R2MediaFile>>(emptyList()) }
    var mediaTotalBytes by remember { mutableStateOf(0L) }
    var liveRooms by remember { mutableStateOf<List<LiveRoomItem>>(emptyList()) }
    var recentCalls by remember { mutableStateOf<List<AdminCallActivity>>(emptyList()) }

    fun refreshAllData() {
        isRefreshing = true
        AdminApiClient.fetchStats(context) { ok, s, rec, err ->
            if (ok && s != null) {
                stats = s
                recentUsers = rec
            } else if (!err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
            isRefreshing = false
        }
        AdminApiClient.fetchUsers(context) { ok, list, _ ->
            if (ok) allUsers = list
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
    }

    LaunchedEffect(Unit) {
        refreshAllData()
    }

    val bgColor = if (isDark) AdminBgDark else AdminBgLight
    val surfaceColor = if (isDark) AdminCardDark else AdminCardLight
    val borderColor = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            containerColor = bgColor,
            topBar = {
                Surface(
                    color = surfaceColor,
                    shadowElevation = 2.dp
                ) {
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
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(AdminBlue, Color(0xFF1E3A8A))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AdminPanelSettings,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "إدارة المحلة",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                        Icon(
                                            imageVector = Icons.Default.VerifiedUser,
                                            contentDescription = null,
                                            tint = AdminBlue,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = currentManager.email,
                                        fontSize = 11.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                }
                            }

                            IconButton(
                                onClick = { refreshAllData() },
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (isDark) Color(0xFF283548) else Color(0xFFEFF6FF))
                            ) {
                                if (isRefreshing) {
                                    CircularProgressIndicator(
                                        color = AdminBlue,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "تحديث البيانات",
                                        tint = AdminBlue,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = borderColor, thickness = 0.8.dp)
                    }
                }
            },
            bottomBar = {
                Surface(
                    color = surfaceColor,
                    shadowElevation = 6.dp
                ) {
                    Column(modifier = Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = borderColor, thickness = 0.8.dp)
                        NavigationBar(
                            containerColor = surfaceColor,
                            tonalElevation = 0.dp
                        ) {
                            val navItems = listOf(
                                Triple(0, "الإحصائيات", Icons.Default.Analytics),
                                Triple(1, "الحسابات", Icons.Default.People),
                                Triple(2, "الإشعارات", Icons.Default.Campaign),
                                Triple(3, "البيانات", Icons.Default.Dns),
                                Triple(4, "النظام", Icons.Default.Settings)
                            )
                            navItems.forEach { (idx, label, icon) ->
                                val selected = selectedTab == idx
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { selectedTab = idx },
                                    icon = {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = label,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            fontFamily = TajawalFontFamily,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = AdminBlue,
                                        selectedTextColor = AdminBlue,
                                        indicatorColor = if (isDark) Color(0xFF1E3A8A) else Color(0xFFDBEAFE),
                                        unselectedIconColor = textSecondary,
                                        unselectedTextColor = textSecondary
                                    )
                                )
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
                    0 -> StatsOverviewTab(
                        stats = stats,
                        recentUsers = recentUsers,
                        isDark = isDark,
                        onOpenUsers = { selectedTab = 1 },
                        onOpenBroadcasts = { selectedTab = 2 },
                        onOpenData = { selectedTab = 3 }
                    )
                    1 -> UsersManagementTab(
                        users = allUsers,
                        isDark = isDark,
                        onRefresh = { refreshAllData() }
                    )
                    2 -> BroadcastsManagementTab(
                        broadcasts = broadcasts,
                        isDark = isDark,
                        onRefresh = { refreshAllData() }
                    )
                    3 -> DataRoomsAndMediaTab(
                        stats = stats,
                        mediaFiles = mediaFiles,
                        mediaTotalBytes = mediaTotalBytes,
                        liveRooms = liveRooms,
                        recentCalls = recentCalls,
                        isDark = isDark,
                        onRefresh = { refreshAllData() }
                    )
                    4 -> AdminSettingsTab(
                        manager = currentManager,
                        stats = stats,
                        isDark = isDark,
                        onToggleTheme = onToggleTheme,
                        onRefresh = { refreshAllData() },
                        onSignOut = onSignOut
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsOverviewTab(
    stats: AdminStats?,
    recentUsers: List<AdminUser>,
    isDark: Boolean,
    onOpenUsers: () -> Unit,
    onOpenBroadcasts: () -> Unit,
    onOpenData: () -> Unit
) {
    val cardBg = if (isDark) AdminCardDark else AdminCardLight
    val border = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = AdminBlue,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF1D4ED8), Color(0xFF0F172A))
                            )
                        )
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "ملخص المنصة المباشر",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                                Text(
                                    text = "ربط مباشر مع قاعدة البيانات والتخزين السحابي",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0x3310B981)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(StatusEmerald)
                                    )
                                    Text(
                                        text = "متصل",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HeroMiniStat(
                                label = "الحسابات",
                                value = "${stats?.usersTotal ?: 0}",
                                modifier = Modifier.weight(1f)
                            )
                            HeroMiniStat(
                                label = "المتصلون الآن",
                                value = "${stats?.usersOnline ?: 0}",
                                modifier = Modifier.weight(1f)
                            )
                            HeroMiniStat(
                                label = "حجم البيانات",
                                value = formatByteSize(stats?.r2TotalBytes ?: 0L),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "إحصائيات الحسابات والنشاط",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    title = "المشرفون والأدمن",
                    value = "${(stats?.usersAdmins ?: 0) + (stats?.usersModerators ?: 0)}",
                    subtitle = "${stats?.usersAdmins ?: 0} أدمن • ${stats?.usersModerators ?: 0} مشرف",
                    icon = Icons.Default.Security,
                    accent = StatusIndigo,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenUsers,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "الحسابات المحظورة",
                    value = "${stats?.usersBanned ?: 0}",
                    subtitle = "محظور من الدخول",
                    icon = Icons.Default.Block,
                    accent = StatusRose,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenUsers,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    title = "إجمالي الرسائل",
                    value = "${stats?.totalMessages ?: 0}",
                    subtitle = "${stats?.totalConversations ?: 0} محادثة نشطة",
                    icon = Icons.Default.Message,
                    accent = AdminBlue,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenData,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "المكالمات والصداقات",
                    value = "${stats?.activeCalls ?: 0}",
                    subtitle = "${stats?.totalFriendships ?: 0} علاقة صداقة",
                    icon = Icons.Default.Call,
                    accent = StatusEmerald,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenData,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    title = "الغرف المباشرة",
                    value = "${stats?.activeRoomsTotal ?: 0}",
                    subtitle = "${stats?.totalRoomViewers ?: 0} مشاهد الآن",
                    icon = Icons.Default.MeetingRoom,
                    accent = StatusAmber,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenData,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    title = "الإشعارات العامة",
                    value = "${stats?.totalBroadcasts ?: 0}",
                    subtitle = "${stats?.totalTvChannels ?: 0} قناة بث",
                    icon = Icons.Default.Campaign,
                    accent = AdminBlue,
                    cardBg = cardBg,
                    border = border,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onClick = onOpenBroadcasts,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenData() }
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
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
                            Icon(
                                imageVector = Icons.Default.Storage,
                                contentDescription = null,
                                tint = AdminBlue,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "حجم البيانات والملفات (R2)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                        }
                        Text(
                            text = "${stats?.r2TotalFiles ?: 0} ملف",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = AdminBlue
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StorageBreakdownChip(
                            label = "صور الحسابات",
                            count = stats?.r2AvatarsCount ?: 0,
                            size = formatByteSize(stats?.r2AvatarsBytes ?: 0L),
                            textPrimary = textPrimary,
                            textSecondary = textSecondary
                        )
                        StorageBreakdownChip(
                            label = "وسائط الدردشة",
                            count = stats?.r2ChatMediaCount ?: 0,
                            size = formatByteSize(stats?.r2ChatMediaBytes ?: 0L),
                            textPrimary = textPrimary,
                            textSecondary = textSecondary
                        )
                        StorageBreakdownChip(
                            label = "ملفات أخرى",
                            count = stats?.r2OtherCount ?: 0,
                            size = formatByteSize(stats?.r2OtherBytes ?: 0L),
                            textPrimary = textPrimary,
                            textSecondary = textSecondary
                        )
                    }
                }
            }
        }

        if (recentUsers.isNotEmpty()) {
            item {
                Text(
                    text = "أحدث الحسابات المسجلة",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
            }
            items(recentUsers) { u ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cardBg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenUsers() }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        UserAvatarCircle(u)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = u.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "@${u.username}${if (u.email.isNotBlank()) " • ${u.email}" else ""}",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        RoleBadgePill(u.roleArabic, u.role)
                    }
                }
            }
        }
    }
}

@Composable
private fun UsersManagementTab(
    users: List<AdminUser>,
    isDark: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val cardBg = if (isDark) AdminCardDark else AdminCardLight
    val border = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("all") } // all | online | staff | banned
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<AdminUser?>(null) }
    var deletingUser by remember { mutableStateOf<AdminUser?>(null) }
    var banningUser by remember { mutableStateOf<AdminUser?>(null) }

    val filtered = remember(users, searchQuery, filterMode) {
        val q = searchQuery.trim().lowercase()
        users.filter { u ->
            val matchesFilter = when (filterMode) {
                "online" -> u.isOnline
                "staff" -> u.role == "admin" || u.role == "moderator"
                "banned" -> u.isBanned
                else -> true
            }
            val matchesQuery = q.isEmpty() ||
                u.username.lowercase().contains(q) ||
                u.displayName.lowercase().contains(q) ||
                u.email.lowercase().contains(q) ||
                u.phone.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = AdminBlue)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "مسح")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val filters = listOf(
                        "all" to "الكل (${users.size})",
                        "online" to "متصل (${users.count { it.isOnline }})",
                        "staff" to "إدارة (${users.count { it.role == "admin" || it.role == "moderator" }})",
                        "banned" to "محظور (${users.count { it.isBanned }})"
                    )
                    filters.forEach { (key, label) ->
                        val active = filterMode == key
                        FilterChip(
                            selected = active,
                            onClick = { filterMode = key },
                            label = {
                                Text(
                                    text = label,
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 86.dp),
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
                                text = "لا توجد حسابات مطابقة للبحث",
                                fontFamily = TajawalFontFamily,
                                fontSize = 14.sp,
                                color = textSecondary
                            )
                        }
                    }
                } else {
                    items(filtered, key = { it.id.ifBlank { it.username } }) { user ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = cardBg,
                            border = BorderStroke(
                                1.dp,
                                if (user.isBanned) StatusRose.copy(alpha = 0.5f) else border
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editingUser = user }
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    UserAvatarCircle(user)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = user.displayName,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (user.isBanned) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0xFFFEE2E2)
                                                ) {
                                                    Text(
                                                        text = "محظور",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = StatusRose,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = "@${user.username} • ${if (user.isOnline) "متصل الآن" else "غير متصل"}",
                                            fontSize = 12.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = if (user.isOnline) StatusEmerald else textSecondary
                                        )
                                        if (user.email.isNotBlank() || user.phone.isNotBlank()) {
                                            Text(
                                                text = listOf(user.email, user.phone).filter { it.isNotBlank() }.joinToString(" • "),
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    RoleBadgePill(user.roleArabic, user.role)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { editingUser = user },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("تعديل وصلاحية", fontSize = 11.sp, fontFamily = TajawalFontFamily)
                                    }

                                    if (!user.isSuperManager) {
                                        OutlinedButton(
                                            onClick = {
                                                if (user.isBanned) {
                                                    AdminApiClient.unbanUser(context, user.id.ifBlank { user.username }) { ok, err ->
                                                        if (ok) {
                                                            Toast.makeText(context, "تم فك الحظر عن ${user.username}", Toast.LENGTH_SHORT).show()
                                                            onRefresh()
                                                        } else {
                                                            Toast.makeText(context, err ?: "تعذر فك الحظر", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                } else {
                                                    banningUser = user
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = if (user.isBanned) StatusEmerald else StatusAmber
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            modifier = Modifier.weight(0.85f)
                                        ) {
                                            Icon(
                                                if (user.isBanned) Icons.Default.CheckCircle else Icons.Default.Block,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                if (user.isBanned) "فك الحظر" else "حظر",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }

                                        IconButton(
                                            onClick = { deletingUser = user },
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color(0xFFFEF2F2))
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "حذف",
                                                tint = StatusRose,
                                                modifier = Modifier.size(17.dp)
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

        ExtendedFloatingActionButton(
            onClick = { showCreateDialog = true },
            containerColor = AdminBlue,
            contentColor = Color.White,
            icon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
            text = {
                Text(
                    text = "إنشاء حساب",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold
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
            onSaved = {
                editingUser = null
                onRefresh()
            }
        )
    }

    banningUser?.let { target ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { banningUser = null },
            title = {
                Text(
                    text = "حظر حساب @${target.username}",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "سيتم منع هذا المستخدم من تسجيل الدخول وإرسال الرسائل وإجراء المكالمات فوراً.",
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
                                Toast.makeText(context, "تم حظر الحساب بنجاح", Toast.LENGTH_SHORT).show()
                                banningUser = null
                                onRefresh()
                            } else {
                                Toast.makeText(context, err ?: "فشل الحظر", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRose)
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
        AlertDialog(
            onDismissRequest = { deletingUser = null },
            title = {
                Text(
                    text = "حذف الحساب نهائياً",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = StatusRose
                )
            },
            text = {
                Text(
                    text = "هل أنت متأكد من حذف حساب @${target.username} (${target.displayName})؟ لا يمكن التراجع عن هذا الإجراء.",
                    fontFamily = TajawalFontFamily,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        AdminApiClient.deleteUser(context, target.id.ifBlank { target.username }) { ok, err ->
                            if (ok) {
                                Toast.makeText(context, "تم حذف الحساب", Toast.LENGTH_SHORT).show()
                                deletingUser = null
                                onRefresh()
                            } else {
                                Toast.makeText(context, err ?: "تعذر حذف الحساب", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRose)
                ) {
                    Text("حذف نهائي", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingUser = null }) {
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
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "إنشاء حساب جديد",
                fontFamily = TajawalFontFamily,
                fontWeight = FontWeight.Bold
            )
        },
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
                Text(
                    text = "الصلاحية / الرتبة:",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                RoleSelectorRow(
                    selectedRole = selectedRole,
                    onSelectRole = { selectedRole = it }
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
                        role = selectedRole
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
            TextButton(onClick = onDismiss) {
                Text("إلغاء", fontFamily = TajawalFontFamily)
            }
        }
    )
}

@Composable
private fun EditUserDialog(
    user: AdminUser,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var displayName by remember { mutableStateOf(user.displayName) }
    var email by remember { mutableStateOf(user.email) }
    var phone by remember { mutableStateOf(user.phone) }
    var newPassword by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf(user.role) }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "تعديل @${user.username}",
                fontFamily = TajawalFontFamily,
                fontWeight = FontWeight.Bold
            )
        },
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
                    label = { Text("كلمة مرور جديدة (اتركه فارغاً بدون تغيير)", fontFamily = TajawalFontFamily) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "الصلاحية:",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                RoleSelectorRow(
                    selectedRole = selectedRole,
                    enabled = !user.isSuperManager,
                    onSelectRole = { selectedRole = it }
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    isSaving = true
                    AdminApiClient.updateUser(
                        context = context,
                        targetIdOrUsername = user.id.ifBlank { user.username },
                        displayName = displayName,
                        email = if (user.isSuperManager) null else email,
                        phone = phone,
                        newPassword = newPassword.ifBlank { null },
                        role = selectedRole,
                        isBanned = null,
                        banReason = null
                    ) { ok, err ->
                        isSaving = false
                        if (ok) {
                            Toast.makeText(context, "تم حفظ التعديلات بنجاح", Toast.LENGTH_SHORT).show()
                            onSaved()
                        } else {
                            Toast.makeText(context, err ?: "فشل التعديل", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            ) {
                Text(if (isSaving) "جارٍ الحفظ..." else "حفظ التغييرات", fontFamily = TajawalFontFamily)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", fontFamily = TajawalFontFamily)
            }
        }
    )
}

@Composable
private fun RoleSelectorRow(
    selectedRole: String,
    enabled: Boolean = true,
    onSelectRole: (String) -> Unit
) {
    val roles = listOf(
        "member" to "عضو",
        "moderator" to "مشرف",
        "admin" to "أدمن"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        roles.forEach { (key, label) ->
            val selected = selectedRole.equals(key, ignoreCase = true)
            FilterChip(
                selected = selected,
                enabled = enabled,
                onClick = { onSelectRole(key) },
                label = {
                    Text(
                        text = label,
                        fontFamily = TajawalFontFamily,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp
                    )
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun BroadcastsManagementTab(
    broadcasts: List<AdminBroadcast>,
    isDark: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val cardBg = if (isDark) AdminCardDark else AdminCardLight
    val border = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("high") }
    var isSending by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = AdminBlue
                        )
                        Text(
                            text = "إرسال إشعار لجميع مستخدمي المحلة",
                            fontSize = 16.sp,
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
                        label = { Text("نص الإشعار أو التنبيه", fontFamily = TajawalFontFamily) },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("high" to "عاجل", "medium" to "مهم", "low" to "عادي").forEach { (k, label) ->
                            FilterChip(
                                selected = priority == k,
                                onClick = { priority = k },
                                label = {
                                    Text(label, fontFamily = TajawalFontFamily, fontSize = 12.sp)
                                },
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
                                    Toast.makeText(context, "تم نشر الإشعار بنجاح للجميع", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                } else {
                                    Toast.makeText(context, err ?: "فشل الإرسال", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AdminBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isSending) "جارٍ الإرسال..." else "نشر الإشعار الآن",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "سجل الإشعارات المنشورة (${broadcasts.size})",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
        }

        items(broadcasts, key = { it.id }) { item ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            fontSize = 15.sp,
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
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "حذف",
                                tint = StatusRose,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = item.content,
                        fontSize = 13.sp,
                        fontFamily = TajawalFontFamily,
                        color = textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = item.author,
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = AdminBlue
                        )
                        Text(
                            text = formatTimestampArabic(item.createdAt),
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DataRoomsAndMediaTab(
    stats: AdminStats?,
    mediaFiles: List<R2MediaFile>,
    mediaTotalBytes: Long,
    liveRooms: List<LiveRoomItem>,
    recentCalls: List<AdminCallActivity>,
    isDark: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val cardBg = if (isDark) AdminCardDark else AdminCardLight
    val border = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    var subTab by remember { mutableStateOf(0) } // 0: ملفات التخزين, 1: الغرف المباشرة, 2: سجل المكالمات

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                Triple(0, "ملفات R2 (${mediaFiles.size})", Icons.Default.FolderOpen),
                Triple(1, "الغرف (${liveRooms.size})", Icons.Default.LiveTv),
                Triple(2, "المكالمات (${recentCalls.size})", Icons.Default.Call)
            ).forEach { (idx, label, icon) ->
                val active = subTab == idx
                FilterChip(
                    selected = active,
                    onClick = { subTab = idx },
                    leadingIcon = {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = {
                        Text(
                            text = label,
                            fontFamily = TajawalFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (subTab) {
                0 -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = cardBg,
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "إجمالي مساحة التخزين السحابي (R2)",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    Text(
                                        text = "${stats?.r2TotalFiles ?: mediaFiles.size} ملف مخزن",
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                }
                                Text(
                                    text = formatByteSize(stats?.r2TotalBytes ?: mediaTotalBytes),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = AdminBlue
                                )
                            }
                        }
                    }
                    items(mediaFiles, key = { it.key }) { file ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (file.category == "avatar") Icons.Default.Image else Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = AdminBlue,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.key.substringAfterLast('/'),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatByteSize(file.size)} • ${formatTimestampArabic(file.uploaded)}",
                                        fontSize = 11.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        AdminApiClient.deleteMediaFile(context, file.key) { ok, err ->
                                            if (ok) {
                                                Toast.makeText(context, "تم حذف الملف من التخزين", Toast.LENGTH_SHORT).show()
                                                onRefresh()
                                            } else {
                                                Toast.makeText(context, err ?: "تعذر حذف الملف", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = StatusRose)
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (liveRooms.isEmpty()) {
                        item {
                            Text(
                                text = "لا توجد غرف بث نشطة حالياً",
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    } else {
                        items(liveRooms, key = { "${it.type}_${it.id}" }) { room ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = cardBg,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.OndemandVideo,
                                        contentDescription = null,
                                        tint = StatusAmber,
                                        modifier = Modifier.size(26.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = room.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${room.typeLabel} • المضيف: ${room.host} • ${room.viewers} مشاهد",
                                            fontSize = 11.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = textSecondary
                                        )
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
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRose),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("إغلاق", fontSize = 11.sp, fontFamily = TajawalFontFamily)
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    items(recentCalls, key = { it.roomId }) { call ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Call,
                                    contentDescription = null,
                                    tint = if (call.status == "connected") StatusEmerald else AdminBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${call.callerName} → ${call.receiverId}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    Text(
                                        text = "${if (call.isVideo) "فيديو" else "صوتية"} • ${call.status} • ${formatTimestampArabic(call.createdAt)}",
                                        fontSize = 11.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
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

@Composable
private fun AdminSettingsTab(
    manager: AdminUser,
    stats: AdminStats?,
    isDark: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val cardBg = if (isDark) AdminCardDark else AdminCardLight
    val border = if (isDark) AdminBorderDark else AdminBorderLight
    val textPrimary = if (isDark) Color(0xFFF8FAFC) else AdminNavy
    val textSecondary = if (isDark) Color(0xFF94A3B8) else AdminSlate

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    UserAvatarCircle(manager, sizeDp = 58)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = manager.displayName,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = manager.email,
                            fontSize = 13.sp,
                            fontFamily = TajawalFontFamily,
                            color = AdminBlue
                        )
                        Text(
                            text = "صلاحية المدير الأعلى للنظام (Google OAuth Verified)",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textSecondary
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "حالة الخوادم المرتبطة",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = textPrimary
                    )
                    ServerHealthRow("خادم API الرئيسي", AdminApiClient.getBaseUrl(context), true, textPrimary, textSecondary)
                    ServerHealthRow("قاعدة بيانات D1", if (stats?.d1Healthy != false) "متصلة وتعمل" else "وضع الطوارئ KV", stats?.d1Healthy != false, textPrimary, textSecondary)
                    ServerHealthRow("تخزين الوسائط R2", if (stats?.r2Healthy != false) "متصل" else "غير متصل", stats?.r2Healthy != false, textPrimary, textSecondary)
                    ServerHealthRow("ذاكرة KV الفورية", if (stats?.kvHealthy != false) "متصلة" else "غير متصلة", stats?.kvHealthy != false, textPrimary, textSecondary)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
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
                        Icon(
                            imageVector = if (isDark) Icons.Default.DarkMode else Icons.Default.LightMode,
                            contentDescription = null,
                            tint = AdminBlue
                        )
                        Text(
                            text = "المظهر الليلي الداكن",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                    Switch(
                        checked = isDark,
                        onCheckedChange = onToggleTheme
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("مزامنة الآن", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = onSignOut,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRose),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تسجيل الخروج", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HeroMiniStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0x26FFFFFF),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = TajawalFontFamily,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontFamily = TajawalFontFamily,
                color = Color(0xFFE2E8F0)
            )
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    cardBg: Color,
    border: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textSecondary
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = value,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                fontFamily = TajawalFontFamily,
                color = textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StorageBreakdownChip(
    label: String,
    count: Int,
    size: String,
    textPrimary: Color,
    textSecondary: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = size,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = textPrimary
        )
        Text(
            text = "$label ($count)",
            fontSize = 10.sp,
            fontFamily = TajawalFontFamily,
            color = textSecondary
        )
    }
}

@Composable
private fun UserAvatarCircle(user: AdminUser, sizeDp: Int = 44) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(Color(0xFFDBEAFE))
            .border(1.5.dp, if (user.isOnline) StatusEmerald else Color(0xFFCBD5E1), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (user.avatarUrl.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(user.avatarUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = user.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = user.displayName.take(1).uppercase(),
                fontSize = (sizeDp / 2.5f).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = AdminBlue
            )
        }
    }
}

@Composable
private fun RoleBadgePill(label: String, role: String) {
    val (bg, fg) = when (role.lowercase()) {
        "admin" -> Color(0xFFEEF2FF) to StatusIndigo
        "moderator" -> Color(0xFFDBEAFE) to AdminBlue
        else -> Color(0xFFF1F5F9) to AdminSlate
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ServerHealthRow(
    title: String,
    detail: String,
    healthy: Boolean,
    textPrimary: Color,
    textSecondary: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary
            )
            Text(
                text = detail,
                fontSize = 11.sp,
                fontFamily = TajawalFontFamily,
                color = textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (healthy) Icons.Default.CloudDone else Icons.Default.CloudOff,
            contentDescription = null,
            tint = if (healthy) StatusEmerald else StatusAmber,
            modifier = Modifier.size(20.dp)
        )
    }
}
