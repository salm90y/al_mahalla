package com.almahala.netplay.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.network.CloudflareClient

enum class RoomType {
    YOUTUBE,
    MOVIES_SERIES,
    TV_CHANNELS,
    M3U_ADMIN
}

data class RoomItemData(
    val type: RoomType,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeText: String = "نشط"
)

@Composable
fun RoomsScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isDark = isAppInDarkTheme()
    val isAdmin = remember { AppSettingsManager.isCurrentUserManagerOnly(context) }
    var currentUserProfile by remember { mutableStateOf(com.almahala.netplay.UserManager.getCurrentUser(context)) }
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
    val lifecycleOwner = LocalLifecycleOwner.current

    fun refreshM3uRooms(canAccessM3u: Boolean) {
        if (!canAccessM3u) {
            accessibleM3uRooms.clear()
            return
        }
        CloudflareClient.fetchAccessibleM3uRooms(context) { list ->
            accessibleM3uRooms.clear()
            accessibleM3uRooms.addAll(list)
        }
    }

    fun refreshRoomsAccess() {
        val localProfile = com.almahala.netplay.UserManager.getCurrentUser(context)
        if (localProfile != null) {
            currentUserProfile = localProfile
        }
        val localIsManager = isAdmin || (localProfile?.let {
            it.id.equals("u_ahmed_1986", ignoreCase = true) ||
                it.username.equals("ahmed", ignoreCase = true) ||
                it.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
        } == true)
        refreshM3uRooms(localIsManager || (localProfile?.allowM3uRoom ?: false))
        CloudflareClient.refreshCurrentUserFlags(context) { updated ->
            if (updated != null) {
                currentUserProfile = updated
                val nextIsManager = isAdmin ||
                    updated.id.equals("u_ahmed_1986", ignoreCase = true) ||
                    updated.username.equals("ahmed", ignoreCase = true) ||
                    updated.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
                refreshM3uRooms(nextIsManager || updated.allowM3uRoom)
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

    val titleColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val subtitleColor = if (isDark) DarkTextSecondary else Color(0xFF64748B)
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.28f) else Color(0xFFEFF6FF)
    val searchBg = if (isDark) DarkSurface else Color(0xFFEEF4FB)

    var searchQuery by remember { mutableStateOf("") }

    val allContentRooms = remember(isManager, allowYoutube, allowMovies, allowTv, allowM3u, accessibleM3uRooms.size) {
        buildList {
            if (allowYoutube) {
                add(
                    RoomItemData(
                        type = RoomType.YOUTUBE,
                        title = "غرفة اليوتيوب والسينما",
                        subtitle = "مشاهدة جماعية متزامنة بجودة عالية",
                        icon = Icons.Default.PlayCircleFilled,
                        badgeText = "YouTube"
                    )
                )
            }
            if (allowMovies) {
                add(
                    RoomItemData(
                        type = RoomType.MOVIES_SERIES,
                        title = "أفلام ومسلسلات",
                        subtitle = "صالة سينما وبث مشترك مع الأصدقاء",
                        icon = Icons.Default.Theaters,
                        badgeText = "HD"
                    )
                )
            }
            if (allowTv) {
                add(
                    RoomItemData(
                        type = RoomType.TV_CHANNELS,
                        title = "قنوات تلفزيونية",
                        subtitle = "بث القنوات الفضائية والرياضية",
                        icon = Icons.Default.Tv,
                        badgeText = "مباشر"
                    )
                )
            }
            if (hasM3uAccess) {
                add(
                    RoomItemData(
                        type = RoomType.M3U_ADMIN,
                        title = "غرفة M3U",
                        subtitle = if (isManager) {
                            "غرف المشاهدة الخاصة (M3U / TS / MP4) من الإدارة (${accessibleM3uRooms.size})"
                        } else {
                            "غرف البث المخصصة لك (${accessibleM3uRooms.size})"
                        },
                        icon = Icons.Default.PlaylistPlay,
                        badgeText = if (isManager) "أدمن" else "متاح"
                    )
                )
            }
        }
    }

    fun openRoom(room: RoomItemData) {
        when (room.type) {
            RoomType.YOUTUBE -> if (allowYoutube) navController.navigate("youtube_lobby")
            RoomType.MOVIES_SERIES -> if (allowMovies) navController.navigate("movies_lobby")
            RoomType.TV_CHANNELS -> if (allowTv) navController.navigate("tv_lobby")
            RoomType.M3U_ADMIN -> if (hasM3uAccess) navController.navigate("m3u_lobby")
        }
    }

    val trimmedQuery = searchQuery.trim()
    val filteredRooms = remember(trimmedQuery, allContentRooms) {
        allContentRooms.filter { room ->
            trimmedQuery.isEmpty() ||
                room.title.contains(trimmedQuery, ignoreCase = true) ||
                room.subtitle.contains(trimmedQuery, ignoreCase = true) ||
                room.badgeText.contains(trimmedQuery, ignoreCase = true)
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(getAppScreenBackground())
            .statusBarsPadding(),
        containerColor = getAppScreenBackground()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Sleek Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "الغرف",
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = titleColor
                    )
                    Text(
                        text = "اختر نوع الغرفة للمشاهدة والتواصل",
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = subtitleColor
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = primarySoft,
                    border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = "${allContentRooms.size} غرف",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = primaryBlue,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // 2. Search Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(searchBg)
                        .border(1.dp, borderColor, RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "بحث",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(17.dp)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { focusManager.clearFocus() }
                        ),
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 13.sp,
                            fontFamily = TajawalFontFamily,
                            color = titleColor
                        ),
                        cursorBrush = SolidColor(primaryBlue),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "ابحث عن غرفة أو بث مباشر...",
                                    fontSize = 12.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            innerTextField()
                        }
                    )

                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(22.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "مسح",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // 3. Rooms Cards
            if (filteredRooms.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 32.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .shadow(3.dp, RoundedCornerShape(18.dp))
                                .background(primaryBlue, RoundedCornerShape(18.dp)),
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
                            text = if (allContentRooms.isEmpty()) "لا توجد غرف متاحة لحسابك حالياً" else "لا توجد غرف مطابقة",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = titleColor,
                            textAlign = TextAlign.Center
                        )
                        if (allContentRooms.isEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "يمكن لمدير التطبيق إظهار الغرف المسموحة لحسابك من لوحة الإدارة",
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                color = subtitleColor,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 92.dp)
                ) {
                    item {
                        RoomSectionHeader(
                            title = "الغرف التفاعلية والبث المباشر",
                            titleColor = titleColor
                        )
                    }

                    items(filteredRooms, key = { it.type.name }) { room ->
                        FeaturedRoomCard(
                            room = room,
                            surfaceBg = surfaceBg,
                            borderColor = borderColor,
                            titleColor = titleColor,
                            subtitleColor = subtitleColor,
                            primaryBlue = primaryBlue,
                            primarySoft = primarySoft,
                            onClick = { openRoom(room) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomSectionHeader(
    title: String,
    titleColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(15.dp)
                .clip(CircleShape)
                .background(PrimaryBlue)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = titleColor
        )
    }
}

@Composable
private fun FeaturedRoomCard(
    room: RoomItemData,
    surfaceBg: Color,
    borderColor: Color,
    titleColor: Color,
    subtitleColor: Color,
    primaryBlue: Color,
    primarySoft: Color,
    onClick: () -> Unit
) {
    val isAdminM3u = room.type == RoomType.M3U_ADMIN
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = surfaceBg,
        shadowElevation = 2.dp,
        border = BorderStroke(
            width = if (isAdminM3u) 1.3.dp else 1.dp,
            color = if (isAdminM3u) primaryBlue.copy(alpha = 0.45f) else borderColor
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        Brush.linearGradient(
                            if (isAdminM3u) {
                                listOf(Color(0xFF1E3A8A), Color(0xFF2563EB))
                            } else {
                                listOf(Color(0xFF2563EB), Color(0xFF0EA5E9))
                            }
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = room.icon,
                    contentDescription = room.title,
                    tint = Color.White,
                    modifier = Modifier.size(23.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = room.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = primarySoft
                    ) {
                        Text(
                            text = room.badgeText,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = primaryBlue,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = room.subtitle,
                    fontSize = 11.5.sp,
                    fontFamily = TajawalFontFamily,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
                color = primaryBlue,
                modifier = Modifier.height(32.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "دخول",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}
