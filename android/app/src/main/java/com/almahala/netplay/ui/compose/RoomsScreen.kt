package com.almahala.netplay.ui.compose

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.MainActivity
import com.almahala.netplay.network.CloudflareClient

enum class RoomType {
    YOUTUBE,
    MOVIES_SERIES,
    TV_CHANNELS,
    M3U_ADMIN,
    PS1_GAMES
}

private enum class RoomFilterCategory(val label: String, val icon: ImageVector) {
    ALL("جميع الغرف", Icons.Default.GridView),
    LIVE("بث مباشر", Icons.Default.WifiTethering),
    MOVIES("أفلام ومسلسلات", Icons.Default.Movie),
    TV("قنوات تلفزيونية", Icons.Default.Tv),
    M3U("ملفات M3U", Icons.Default.PlaylistPlay),
    GAMES("ألعاب PS1", Icons.Default.SportsEsports)
}

data class RoomItemData(
    val type: RoomType,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeText: String = "نشط",
    val featureChip1: String = "",
    val featureChip1Icon: ImageVector = Icons.Default.Layers,
    val featureChip2: String = "",
    val isLiveChip: Boolean = false,
    val activeRoomsCount: Int = 0,
    val activeMembersCount: Int = 0
)

@Composable
fun RoomsScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val isAdmin = remember { AppSettingsManager.isCurrentUserManagerOnly(context) }
    var currentUserProfile by remember { mutableStateOf(com.almahala.netplay.UserManager.getCurrentUser(context)) }
    val profileRevision = com.almahala.netplay.UserManager.profileRevision
    LaunchedEffect(profileRevision) {
        val latestLocal = com.almahala.netplay.UserManager.getCurrentUser(context)
        if (latestLocal != null) {
            currentUserProfile = latestLocal
        }
    }
    val isManager = isAdmin || (currentUserProfile?.let {
        it.id.equals("u_ahmed_1986", ignoreCase = true) ||
            it.username.equals("ahmed", ignoreCase = true) ||
            it.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
    } == true)
    val allowYoutube = isManager || (currentUserProfile?.allowYoutubeRoom ?: true)
    val allowMovies = isManager || (currentUserProfile?.allowMoviesRoom ?: false)
    val allowTv = isManager || (currentUserProfile?.allowTvRoom ?: false)
    val allowM3u = isManager || (currentUserProfile?.allowM3uRoom ?: false)
    val accessibleM3uRooms = remember { mutableStateListOf<CloudflareClient.M3uRoomItem>() }
    val pendingInvites = YouTubeRoomManager.pendingInvitesState
    val lifecycleOwner = LocalLifecycleOwner.current

    // Real live counts fetched from backend managers (zero fake data)
    var ytRoomsCount by remember { mutableStateOf(0) }
    var ytMembersCount by remember { mutableStateOf(0) }
    var moviesRoomsCount by remember { mutableStateOf(0) }
    var moviesMembersCount by remember { mutableStateOf(0) }
    var tvRoomsCount by remember { mutableStateOf(0) }
    var tvMembersCount by remember { mutableStateOf(0) }

    var selectedCategory by remember { mutableStateOf(RoomFilterCategory.ALL) }
    var showPs1RoomDialog by remember { mutableStateOf(false) }

    fun refreshM3uRooms() {
        CloudflareClient.fetchAccessibleM3uRooms(context) { list ->
            accessibleM3uRooms.clear()
            accessibleM3uRooms.addAll(list)
        }
    }

    fun refreshLiveStats() {
        if (allowYoutube) {
            YouTubeRoomManager.fetchRealPublicRooms(context) { rooms ->
                ytRoomsCount = rooms.size
                ytMembersCount = rooms.sumOf { it.viewersCount.coerceAtLeast(0) }
            }
        }
        if (allowMovies) {
            MoviesRoomManager.fetchRealPublicRooms(context) { rooms ->
                moviesRoomsCount = rooms.size
                moviesMembersCount = rooms.sumOf { it.viewersCount.coerceAtLeast(0) }
            }
        }
        if (allowTv) {
            TvChannelsRoomManager.fetchRealPublicRooms(context) { rooms ->
                tvRoomsCount = rooms.size
                tvMembersCount = rooms.sumOf { it.viewersCount.coerceAtLeast(0) }
            }
        }
    }

    fun refreshRoomsAccess() {
        val localProfile = com.almahala.netplay.UserManager.getCurrentUser(context)
        if (localProfile != null) {
            currentUserProfile = localProfile
        }
        refreshM3uRooms()
        refreshLiveStats()
        YouTubeRoomManager.fetchPendingRoomInvites(context) {}
        CloudflareClient.refreshCurrentUserFlags(context) { updated ->
            if (updated != null) {
                currentUserProfile = updated
                refreshM3uRooms()
            }
        }
    }

    LaunchedEffect(isAdmin) {
        refreshRoomsAccess()
    }

    DisposableEffect(lifecycleOwner, navController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshRoomsAccess()
            }
        }
        val destListener = NavController.OnDestinationChangedListener { _, destination, _ ->
            if (destination.route == BottomTab.Rooms.route) {
                refreshRoomsAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        navController.addOnDestinationChangedListener(destListener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            navController.removeOnDestinationChangedListener(destListener)
        }
    }

    val hasM3uAccess = isManager || allowM3u

    val allContentRooms = remember(
        isManager,
        allowYoutube,
        allowMovies,
        allowTv,
        allowM3u,
        accessibleM3uRooms.size,
        ytRoomsCount,
        ytMembersCount,
        moviesRoomsCount,
        moviesMembersCount,
        tvRoomsCount,
        tvMembersCount
    ) {
        buildList {
            if (allowYoutube) {
                add(
                    RoomItemData(
                        type = RoomType.YOUTUBE,
                        title = "غرفة اليوتيوب والسينما",
                        subtitle = "مشاهدة جماعية متزامنة بجودة عالية",
                        icon = Icons.Default.PlayCircleFilled,
                        badgeText = "YouTube",
                        featureChip1 = "غرفة فرعية",
                        featureChip1Icon = Icons.Default.Layers,
                        featureChip2 = "بث مباشر",
                        isLiveChip = true,
                        activeRoomsCount = ytRoomsCount,
                        activeMembersCount = ytMembersCount
                    )
                )
            }
            if (allowMovies) {
                add(
                    RoomItemData(
                        type = RoomType.MOVIES_SERIES,
                        title = "الأفلام والمسلسلات",
                        subtitle = "صالة سينما وبث مشترك مع الأصدقاء",
                        icon = Icons.Default.Theaters,
                        badgeText = "HD",
                        featureChip1 = "جودة عالية",
                        featureChip1Icon = Icons.Default.Hd,
                        featureChip2 = "محتوى متجدد",
                        isLiveChip = false,
                        activeRoomsCount = moviesRoomsCount,
                        activeMembersCount = moviesMembersCount
                    )
                )
            }
            if (allowTv) {
                add(
                    RoomItemData(
                        type = RoomType.TV_CHANNELS,
                        title = "القنوات التلفزيونية",
                        subtitle = "بث القنوات الفضائية والرياضية",
                        icon = Icons.Default.Tv,
                        badgeText = "TV",
                        featureChip1 = "قنوات متنوعة",
                        featureChip1Icon = Icons.Default.Tv,
                        featureChip2 = "بث مباشر",
                        isLiveChip = true,
                        activeRoomsCount = tvRoomsCount,
                        activeMembersCount = tvMembersCount
                    )
                )
            }
            if (hasM3uAccess) {
                add(
                    RoomItemData(
                        type = RoomType.M3U_ADMIN,
                        title = "غرفة ملفات M3U",
                        subtitle = "تشغيل قوائم المشاهدة (M3U / TS / ...)",
                        icon = Icons.Default.PlaylistPlay,
                        badgeText = "M3U",
                        featureChip1 = "إضافة قوائم",
                        featureChip1Icon = Icons.Default.AddCircleOutline,
                        featureChip2 = "دعم عدة صيغ",
                        isLiveChip = false,
                        activeRoomsCount = accessibleM3uRooms.size,
                        activeMembersCount = 0
                    )
                )
            }
            add(
                RoomItemData(
                    type = RoomType.PS1_GAMES,
                    title = "غرفة ألعاب PS1",
                    subtitle = "محاكي بلايستيشن 1 ولعب جماعي أونلاين",
                    icon = Icons.Default.SportsEsports,
                    badgeText = "PS1",
                    featureChip1 = "لعب جماعي",
                    featureChip1Icon = Icons.Default.SportsEsports,
                    featureChip2 = "مزامنة مباشرة",
                    isLiveChip = false,
                    activeRoomsCount = 0,
                    activeMembersCount = 0
                )
            )
        }
    }

    val availableCategories = remember(allowYoutube, allowMovies, allowTv, hasM3uAccess) {
        buildList {
            add(RoomFilterCategory.ALL)
            if (allowYoutube || allowTv) add(RoomFilterCategory.LIVE)
            if (allowMovies) add(RoomFilterCategory.MOVIES)
            if (allowTv) add(RoomFilterCategory.TV)
            if (hasM3uAccess) add(RoomFilterCategory.M3U)
            add(RoomFilterCategory.GAMES)
        }
    }

    LaunchedEffect(availableCategories) {
        if (selectedCategory !in availableCategories) {
            selectedCategory = RoomFilterCategory.ALL
        }
    }

    fun openRoom(room: RoomItemData) {
        when (room.type) {
            RoomType.YOUTUBE -> if (allowYoutube) navController.navigate("youtube_lobby")
            RoomType.MOVIES_SERIES -> if (allowMovies) navController.navigate("movies_lobby")
            RoomType.TV_CHANNELS -> if (allowTv) navController.navigate("tv_lobby")
            RoomType.M3U_ADMIN -> if (hasM3uAccess) navController.navigate("m3u_lobby")
            RoomType.PS1_GAMES -> navController.navigate("ps1_room") { launchSingleTop = true }
        }
    }

    val filteredRooms = remember(selectedCategory, allContentRooms) {
        when (selectedCategory) {
            RoomFilterCategory.ALL -> allContentRooms
            RoomFilterCategory.LIVE -> allContentRooms.filter { it.type == RoomType.YOUTUBE || it.type == RoomType.TV_CHANNELS }
            RoomFilterCategory.MOVIES -> allContentRooms.filter { it.type == RoomType.MOVIES_SERIES }
            RoomFilterCategory.TV -> allContentRooms.filter { it.type == RoomType.TV_CHANNELS }
            RoomFilterCategory.M3U -> allContentRooms.filter { it.type == RoomType.M3U_ADMIN }
            RoomFilterCategory.GAMES -> allContentRooms.filter { it.type == RoomType.PS1_GAMES }
        }
    }

    val filteredInvites = remember(selectedCategory, pendingInvites.toList()) {
        pendingInvites.filter { inv ->
            val t = inv.roomType.lowercase()
            when (selectedCategory) {
                RoomFilterCategory.ALL -> true
                RoomFilterCategory.LIVE -> t == "youtube" || t == "tv" || t.isBlank()
                RoomFilterCategory.MOVIES -> t == "movies"
                RoomFilterCategory.TV -> t == "tv"
                RoomFilterCategory.M3U -> t == "m3u"
                RoomFilterCategory.GAMES -> t == "ps1" || t == "games"
            }
        }
    }

    val invitedOnlyM3uRooms = remember(hasM3uAccess, selectedCategory, accessibleM3uRooms.toList(), filteredInvites) {
        if (hasM3uAccess || (selectedCategory != RoomFilterCategory.ALL && selectedCategory != RoomFilterCategory.M3U)) {
            emptyList()
        } else {
            val inviteRoomIds = filteredInvites.map { it.roomId }.toSet()
            accessibleM3uRooms.filter { m -> !inviteRoomIds.contains(m.roomId) }
        }
    }

    fun openInvitedRoom(inv: RoomInviteItem) {
        YouTubeRoomManager.respondToRoomInvite(context, inv.id, "accepted")
        val resolvedType = inv.roomType.ifBlank {
            when {
                inv.roomId.startsWith("mov_", ignoreCase = true) || inv.roomCode.startsWith("#MOV", ignoreCase = true) -> "movies"
                inv.roomId.startsWith("tv_", ignoreCase = true) || inv.roomCode.startsWith("#TV", ignoreCase = true) -> "tv"
                inv.roomId.startsWith("m3u_", ignoreCase = true) || inv.roomCode.startsWith("#M3U", ignoreCase = true) -> "m3u"
                else -> "youtube"
            }
        }
        when (resolvedType) {
            "movies" -> {
                MoviesRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                    if (latest == null) {
                        Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                        return@getRoomLatest
                    }
                    RoomNavState.setRoom(
                        roomId = inv.roomId,
                        streamUrl = latest.streamUrl,
                        roomTitle = latest.title.ifBlank { inv.roomTitle },
                        roomCode = latest.roomCode.ifBlank { inv.roomCode },
                        isStealth = false
                    )
                    try {
                        navController.navigate("movies_room") { launchSingleTop = true }
                    } catch (_: Throwable) {}
                }
            }
            "tv" -> {
                TvChannelsRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                    if (latest == null) {
                        Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                        return@getRoomLatest
                    }
                    RoomNavState.setRoom(
                        roomId = inv.roomId,
                        streamUrl = latest.streamUrl,
                        roomTitle = latest.title.ifBlank { inv.roomTitle },
                        roomCode = latest.roomCode.ifBlank { inv.roomCode },
                        isStealth = false
                    )
                    try {
                        navController.navigate("tv_room") { launchSingleTop = true }
                    } catch (_: Throwable) {}
                }
            }
            "m3u" -> {
                CloudflareClient.fetchM3uRoomLatestWithStatus(context, inv.roomId) { latest, httpCode ->
                    if (latest == null || httpCode == 403 || httpCode == 404) {
                        Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق هذه الغرفة", Toast.LENGTH_SHORT).show()
                        return@fetchM3uRoomLatestWithStatus
                    }
                    RoomNavState.setRoom(
                        roomId = inv.roomId,
                        streamUrl = latest.streamUrl,
                        roomTitle = latest.title.ifBlank { inv.roomTitle },
                        roomCode = latest.roomCode.ifBlank { inv.roomCode },
                        isStealth = false,
                        m3uContent = latest.m3uContent,
                        m3uInvitedIds = latest.invitedUserIds
                    )
                    try {
                        navController.navigate("m3u_room") { launchSingleTop = true }
                    } catch (_: Throwable) {}
                }
            }
            else -> {
                YouTubeRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                    if (latest == null) {
                        Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                        return@getRoomLatest
                    }
                    val vId = latest.videoId
                    val title = latest.title.ifBlank { inv.roomTitle }
                    val code = latest.roomCode.ifBlank { inv.roomCode }
                    YouTubeRoomManager.recordVisitedRoom(
                        context = context.applicationContext,
                        roomId = inv.roomId,
                        roomCode = code,
                        title = title,
                        hostName = latest.hostName.ifBlank { inv.inviterName },
                        hostId = latest.hostId.ifBlank { inv.inviterId },
                        videoId = vId,
                        currentVideoTitle = latest.currentVideoTitle,
                        privacyMode = latest.privacyMode
                    )
                    RoomNavState.setRoom(
                        roomId = inv.roomId,
                        videoId = vId,
                        roomTitle = title,
                        roomCode = code,
                        isStealth = false
                    )
                    try {
                        navController.navigate("youtube_room") { launchSingleTop = true }
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    BlueGlassWaveBackground(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // 1. Hero Header matching reference design (RTL: stacked-layers badge + title on right, rooms counter pill on left)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    BlueGlassHeroLayersBadge(modifier = Modifier.size(62.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "الغرف",
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = tokens.textPrimary,
                            lineHeight = 30.sp
                        )
                        Text(
                            text = "استكشف الغرف وتواصل مع أصدقائك",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = TajawalFontFamily,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Glass Rooms Counter Pill
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = tokens.pillBg,
                    shadowElevation = if (tokens.isBlueGlass) 5.dp else 1.dp,
                    border = BorderStroke(1.2.dp, if (tokens.isBlueGlass) Color.White else tokens.border)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.People,
                            contentDescription = null,
                            tint = tokens.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${allContentRooms.size} غرف",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = tokens.primaryDark
                        )
                    }
                }
            }

            // 2. Horizontal Scrollable Category Filter Strip (Search bar permanently removed!)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 10.dp),
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(availableCategories, key = { it.name }) { category ->
                    val isSelected = selectedCategory == category
                    val pillShape = RoundedCornerShape(24.dp)
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .shadow(
                                elevation = if (isSelected) (if (tokens.isBlueGlass) 8.dp else 3.dp) else 2.dp,
                                shape = pillShape,
                                ambientColor = if (isSelected) tokens.primary.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.08f),
                                spotColor = if (isSelected) tokens.primary.copy(alpha = 0.50f) else Color.Black.copy(alpha = 0.08f)
                            )
                            .clip(pillShape)
                            .background(
                                if (isSelected) {
                                    Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark))
                                } else {
                                    Brush.horizontalGradient(listOf(tokens.pillBg, tokens.surface))
                                }
                            )
                            .border(
                                width = if (isSelected) 1.2.dp else 1.dp,
                                color = if (isSelected) Color.White.copy(alpha = 0.72f) else tokens.border,
                                shape = pillShape
                            )
                            .clickable { selectedCategory = category }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = category.icon,
                                contentDescription = category.label,
                                tint = if (isSelected) Color.White else tokens.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = category.label,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                color = if (isSelected) Color.White else tokens.textPrimary
                            )
                        }
                    }
                }
            }

            // 3. Rooms & Invitations Feed
            if (filteredRooms.isEmpty() && filteredInvites.isEmpty() && invitedOnlyM3uRooms.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    BlueGlassSurfaceCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp),
                        cornerRadius = 24.dp,
                        showCornerWave = true
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .shadow(8.dp, RoundedCornerShape(18.dp), ambientColor = tokens.glow, spotColor = tokens.glow)
                                    .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primary)), RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GridView,
                                    contentDescription = "الغرف",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (allContentRooms.isEmpty()) "لا توجد غرف متاحة لحسابك حالياً" else "لا توجد غرف في هذا التصنيف",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            if (allContentRooms.isEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "يمكن لمدير التطبيق إظهار الغرف المسموحة لحسابك من لوحة الإدارة",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 104.dp)
                ) {
                    if (filteredInvites.isNotEmpty()) {
                        item {
                            RoomSectionHeader(
                                title = "الدعوات الواردة (${filteredInvites.size})",
                                icon = Icons.Default.MarkEmailUnread
                            )
                        }
                        items(filteredInvites, key = { "inv_${it.id}" }) { inv ->
                            val typeLabel = when (inv.roomType.lowercase()) {
                                "movies" -> "أفلام"
                                "tv" -> "قنوات"
                                "m3u" -> "M3U"
                                else -> "يوتيوب"
                            }
                            BlueGlassSurfaceCard(
                                modifier = Modifier.fillMaxWidth(),
                                cornerRadius = 22.dp,
                                showCornerWave = true,
                                accentBorder = true,
                                onClick = { openInvitedRoom(inv) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primary))),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MarkEmailUnread,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(shape = RoundedCornerShape(8.dp), color = tokens.primarySoft) {
                                                Text(
                                                    text = typeLabel,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = tokens.primary,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = inv.roomTitle.ifBlank { "دعوة غرفة مشاهدة" },
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = tokens.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = "دعوة من ${inv.inviterName} • ${inv.roomCode}",
                                            fontSize = 11.5.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = tokens.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { YouTubeRoomManager.respondToRoomInvite(context, inv.id, "declined") },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "رفض",
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(2.dp))
                                    BlueGlassPlayOrbButton(
                                        onClick = { openInvitedRoom(inv) },
                                        size = 38.dp
                                    )
                                }
                            }
                        }
                    }

                    if (invitedOnlyM3uRooms.isNotEmpty()) {
                        item {
                            RoomSectionHeader(
                                title = "غرف خاصة مدعو لها",
                                icon = Icons.Default.PlaylistPlay
                            )
                        }
                        items(invitedOnlyM3uRooms, key = { "m3u_inv_${it.roomId}" }) { mRoom ->
                            FeaturedRoomCard(
                                room = RoomItemData(
                                    type = RoomType.M3U_ADMIN,
                                    title = mRoom.title.ifBlank { "غرفة مشاهدة خاصة" },
                                    subtitle = "غرفة M3U • ${mRoom.roomCode}",
                                    icon = Icons.Default.PlaylistPlay,
                                    badgeText = "مدعو",
                                    featureChip1 = "غرفة خاصة",
                                    featureChip1Icon = Icons.Default.Lock,
                                    featureChip2 = "متاح الآن"
                                ),
                                onClick = {
                                    CloudflareClient.fetchM3uRoomLatestWithStatus(context, mRoom.roomId) { latest, httpCode ->
                                        if (latest == null || httpCode == 403 || httpCode == 404) {
                                            Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق هذه الغرفة", Toast.LENGTH_SHORT).show()
                                            return@fetchM3uRoomLatestWithStatus
                                        }
                                        RoomNavState.setRoom(
                                            roomId = mRoom.roomId,
                                            streamUrl = latest.streamUrl,
                                            roomTitle = latest.title.ifBlank { mRoom.title },
                                            roomCode = latest.roomCode.ifBlank { mRoom.roomCode },
                                            isStealth = false,
                                            m3uContent = latest.m3uContent,
                                            m3uInvitedIds = latest.invitedUserIds
                                        )
                                        try {
                                            navController.navigate("m3u_room") { launchSingleTop = true }
                                        } catch (_: Throwable) {}
                                    }
                                }
                            )
                        }
                    }

                    if (filteredRooms.isNotEmpty()) {
                        item {
                            RoomSectionHeader(
                                title = "الغرف التفاعلية والبث المباشر",
                                icon = Icons.Default.WifiTethering,
                                showSlashes = true
                            )
                        }

                        items(filteredRooms, key = { it.type.name }) { room ->
                            FeaturedRoomCard(
                                room = room,
                                onClick = { openRoom(room) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPs1RoomDialog) {
        Ps1GamesRoomDialog(
            onDismiss = { showPs1RoomDialog = false },
            onStartSingle = {
                showPs1RoomDialog = false
                try {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        putExtra("ACTION", "SINGLE")
                    }
                    context.startActivity(intent)
                } catch (_: Throwable) {
                    Toast.makeText(context, "تعذر فتح غرفة ألعاب PS1", Toast.LENGTH_SHORT).show()
                }
            },
            onCreateRoom = { roomName, roomPass ->
                showPs1RoomDialog = false
                try {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        putExtra("ACTION", "CREATE")
                        putExtra("ROOM_NAME", roomName)
                        putExtra("ROOM_PASS", roomPass)
                    }
                    context.startActivity(intent)
                } catch (_: Throwable) {
                    Toast.makeText(context, "تعذر إنشاء غرفة ألعاب PS1", Toast.LENGTH_SHORT).show()
                }
            },
            onJoinRoom = { roomCode, roomPass ->
                showPs1RoomDialog = false
                try {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        putExtra("ACTION", "JOIN")
                        putExtra("ROOM_CODE", roomCode)
                        putExtra("ROOM_PASS", roomPass)
                    }
                    context.startActivity(intent)
                } catch (_: Throwable) {
                    Toast.makeText(context, "تعذر الانضمام إلى غرفة ألعاب PS1", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun Ps1GamesRoomDialog(
    onDismiss: () -> Unit,
    onStartSingle: () -> Unit,
    onCreateRoom: (roomName: String, roomPass: String) -> Unit,
    onJoinRoom: (roomCode: String, roomPass: String) -> Unit
) {
    val tokens = appTokens()
    var mode by remember { mutableStateOf(0) } // 0: اختيار, 1: إنشاء, 2: انضمام
    var roomName by remember { mutableStateOf("") }
    var roomCode by remember { mutableStateOf("") }
    var roomPass by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        BlueGlassSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 26.dp,
            elevation = 14.dp,
            showCornerWave = true,
            accentBorder = true
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.SportsEsports,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "غرفة ألعاب PS1",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "محاكي بلايستيشن 1 ولعب جماعي أونلاين",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textSecondary
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                when (mode) {
                    0 -> {
                        Button(
                            onClick = onStartSingle,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("تشغيل اللعب الفردي", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                        }

                        OutlinedButton(
                            onClick = { errorText = ""; roomPass = ""; mode = 1 },
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.2.dp, tokens.primary.copy(alpha = 0.65f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.primaryDark),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("إنشاء غرفة لعب جماعي", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                        }

                        OutlinedButton(
                            onClick = { errorText = ""; roomPass = ""; mode = 2 },
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.2.dp, tokens.borderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("الانضمام بكود غرفة", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                        }
                    }

                    1 -> {
                        OutlinedTextField(
                            value = roomName,
                            onValueChange = { roomName = it; errorText = "" },
                            label = { Text("اسم الغرفة (اختياري)", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = roomPass,
                            onValueChange = { roomPass = it },
                            label = { Text("كلمة مرور الغرفة (اختياري)", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { errorText = ""; mode = 0 },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f).height(46.dp)
                            ) {
                                Text("رجوع", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { onCreateRoom(roomName.trim(), roomPass.trim()) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                                modifier = Modifier.weight(1.4f).height(46.dp)
                            ) {
                                Text("إنشاء ودخول", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    2 -> {
                        OutlinedTextField(
                            value = roomCode,
                            onValueChange = { roomCode = it.uppercase().trim(); errorText = "" },
                            label = { Text("كود الغرفة", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = roomPass,
                            onValueChange = { roomPass = it },
                            label = { Text("كلمة المرور (إن وجدت)", fontFamily = TajawalFontFamily, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (errorText.isNotBlank()) {
                            Text(
                                text = errorText,
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFFDC2626)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { errorText = ""; mode = 0 },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f).height(46.dp)
                            ) {
                                Text("رجوع", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = {
                                    if (roomCode.isBlank()) {
                                        errorText = "يرجى إدخال كود الغرفة أولاً"
                                    } else {
                                        onJoinRoom(roomCode.trim(), roomPass.trim())
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                                modifier = Modifier.weight(1.4f).height(46.dp)
                            ) {
                                Text("انضمام الآن", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomSectionHeader(
    title: String,
    icon: ImageVector = Icons.Default.WifiTethering,
    showSlashes: Boolean = false,
    modifier: Modifier = Modifier
) {
    val tokens = appTokens()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(20.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(tokens.primaryLight, tokens.primaryDark)))
        )
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tokens.primary,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = title,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = TajawalFontFamily,
            color = tokens.textPrimary
        )
        if (showSlashes) {
            Spacer(modifier = Modifier.width(10.dp))
            Canvas(modifier = Modifier.size(width = 30.dp, height = 16.dp)) {
                val c1 = tokens.primary.copy(alpha = 0.72f)
                val c2 = tokens.primaryLight.copy(alpha = 0.65f)
                drawLine(c1, Offset(8f, size.height), Offset(18f, 2f), strokeWidth = 2.6f, cap = StrokeCap.Round)
                drawLine(c2, Offset(18f, size.height), Offset(28f, 2f), strokeWidth = 2.4f, cap = StrokeCap.Round)
                drawLine(c1.copy(alpha = 0.45f), Offset(28f, size.height), Offset(38f, 2f), strokeWidth = 2.2f, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun FeaturedRoomCard(
    room: RoomItemData,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    val realMetricText = when {
        room.activeMembersCount > 0 -> "${room.activeMembersCount}"
        room.activeRoomsCount > 0 -> "${room.activeRoomsCount} غرفة"
        else -> null
    }

    BlueGlassSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp,
        elevation = 9.dp,
        showCornerWave = true,
        accentBorder = room.type == RoomType.M3U_ADMIN,
        onClick = onClick
    ) {
        // RTL Row: Start (Right) = Info + Micro-chips, End (Left) = Room Thumbnail Artwork + Play Orb
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Glowing Play/Enter Orb on Right (RTL Start) matching the reference screenshot's action button
            BlueGlassPlayOrbButton(
                onClick = onClick,
                size = 44.dp
            )

            Spacer(modifier = Modifier.width(10.dp))

            // Middle: Badge, Title, Subtitle, Info Micro-Pills
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Badge Pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tokens.primarySoft,
                        border = BorderStroke(0.8.dp, tokens.borderStrong.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = room.badgeText,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = tokens.primaryDark,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                // Bold Title
                Text(
                    text = room.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = TajawalFontFamily,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Concise Description
                Text(
                    text = room.subtitle,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = TajawalFontFamily,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Micro Info Chips Row (real counts only — never hardcoded fake numbers!)
                Spacer(modifier = Modifier.height(1.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (room.featureChip1.isNotBlank()) {
                        RoomMetaChip(
                            label = room.featureChip1,
                            icon = room.featureChip1Icon,
                            iconTint = tokens.primary
                        )
                    }
                    if (room.featureChip2.isNotBlank()) {
                        RoomMetaChip(
                            label = room.featureChip2,
                            showLiveDot = room.isLiveChip,
                            icon = if (room.isLiveChip) null else Icons.Default.Sync,
                            iconTint = tokens.primary
                        )
                    }
                    if (realMetricText != null) {
                        RoomMetaChip(
                            label = realMetricText,
                            icon = Icons.Default.People,
                            iconTint = tokens.textPrimary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Bespoke Glossy Thumbnail Artwork on Left (RTL End)
            RoomCategoryThumbnail(
                type = room.type,
                isLive = room.type == RoomType.YOUTUBE && room.activeRoomsCount > 0
            )
        }
    }
}

@Composable
private fun RoomMetaChip(
    label: String,
    icon: ImageVector? = null,
    iconTint: Color = BlueGlassPrimary,
    showLiveDot: Boolean = false
) {
    val tokens = appTokens()
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (tokens.isBlueGlass) Color(0xEBFFFFFF) else tokens.pillBg,
        border = BorderStroke(0.8.dp, tokens.border.copy(alpha = 0.85f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (showLiveDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444))
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(11.dp)
                )
            }
            Text(
                text = label,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = TajawalFontFamily,
                color = tokens.textPrimary,
                maxLines = 1
            )
        }
    }
}
