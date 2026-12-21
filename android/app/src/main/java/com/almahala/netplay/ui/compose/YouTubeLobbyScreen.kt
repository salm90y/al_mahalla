package com.almahala.netplay.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.almahala.netplay.network.CloudflareClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.launch

// ----------------------------------------------------
// MAIN COMPOSABLE: YouTubeLobbyScreen
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeLobbyScreen(
    onBack: () -> Unit,
    onOpenCreateRoom: () -> Unit = {},
    onEnterRoom: (roomId: String, videoId: String, roomTitle: String, roomCode: String, isStealth: Boolean) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context) }

    // Disable click sound effects as requested
    val localView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        val prevSound = localView.isSoundEffectsEnabled
        localView.isSoundEffectsEnabled = false
        onDispose {
            localView.isSoundEffectsEnabled = prevSound
        }
    }

    // App Owner detection (Owner has stealth mode & force entry capabilities)
    val isAppOwner = remember { YouTubeRoomManager.isAppOwner(context) }
    var isStealthModeActive by remember { mutableStateOf(false) }

    // Real active public & invited/friends rooms state
    val publicRooms = remember { mutableStateListOf<PublicYouTubeRoom>() }
    val visitedRooms = remember { mutableStateListOf<VisitedYouTubeRoom>() }
    var showVisitedRoomsTab by remember { mutableStateOf(false) }
    var roomToDeleteConfirm by remember { mutableStateOf<PublicYouTubeRoom?>(null) }
    var isDeletingRoom by remember { mutableStateOf(false) }
    var isLoadingRooms by remember { mutableStateOf(true) }

    // Join Dialog States
    var isJoinRoomDialogOpen by remember { mutableStateOf(false) }
    var isVerifyingJoin by remember { mutableStateOf(false) }
    var joinErrorMessage by remember { mutableStateOf<String?>(null) }
    var joinRoomCodeInput by remember { mutableStateOf("") }

    // Search query within active rooms
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }

    fun refreshVisitedRooms() {
        val loaded = YouTubeRoomManager.getVisitedRooms(context)
        visitedRooms.clear()
        visitedRooms.addAll(loaded)
    }

    // Refresh real rooms from backend & local storage
    fun refreshRooms() {
        isLoadingRooms = true
        refreshVisitedRooms()
        YouTubeRoomManager.fetchRealPublicRooms(context) { rooms ->
            // Local cache is never proof of friendship or an active invitation.
            // Only server-verified friend/invite rooms are accepted from fetchRealPublicRooms.
            val myRooms = YouTubeRoomManager.loadRoomsLocally(context).filter {
                val isMine = it.hostId.equals(currentUserId, ignoreCase = true) ||
                    (currentUserName.isNotBlank() && it.hostName.equals(currentUserName, ignoreCase = true))
                isAppOwner || isMine || it.privacyMode == RoomPrivacyMode.PUBLIC
            }
            val combined = (rooms + myRooms).distinctBy { it.roomId }.let { list ->
                if (isAppOwner) list else list.filter { r ->
                    val isMine = r.hostId.equals(currentUserId, ignoreCase = true) ||
                        (currentUserName.isNotBlank() && r.hostName.equals(currentUserName, ignoreCase = true))
                    r.privacyMode == RoomPrivacyMode.PUBLIC || r.isInvited || r.isFriendRoom || isMine
                }
            }
            publicRooms.clear()
            publicRooms.addAll(combined)
            isLoadingRooms = false
        }
    }

    // Initial load & auto-refresh on resume
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        refreshRooms()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshRooms()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Filtered real rooms
    val filteredRooms = remember(searchQuery, publicRooms.toList()) {
        if (searchQuery.trim().isEmpty()) {
            publicRooms.toList()
        } else {
            publicRooms.filter {
                it.title.contains(searchQuery.trim(), ignoreCase = true) ||
                it.currentVideoTitle.contains(searchQuery.trim(), ignoreCase = true) ||
                it.hostName.contains(searchQuery.trim(), ignoreCase = true) ||
                it.roomCode.contains(searchQuery.trim(), ignoreCase = true)
            }
        }
    }

    val filteredVisitedRooms = remember(searchQuery, visitedRooms.toList()) {
        if (searchQuery.trim().isEmpty()) {
            visitedRooms.toList()
        } else {
            visitedRooms.filter {
                it.title.contains(searchQuery.trim(), ignoreCase = true) ||
                it.currentVideoTitle.contains(searchQuery.trim(), ignoreCase = true) ||
                it.hostName.contains(searchQuery.trim(), ignoreCase = true) ||
                it.roomCode.contains(searchQuery.trim(), ignoreCase = true)
            }
        }
    }

    // Total online viewers across real rooms
    val totalOnlineViewers = remember(publicRooms.toList()) {
        publicRooms.sumOf { it.viewersCount }
    }

    // Full RTL Layout matching the app theme 100%
    val lobbyTokens = appTokens()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (lobbyTokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                // ====================================================
                // 1. TOP HEADER: Back Button + Title + Quick Actions
                // ====================================================
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Back button
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(36.dp)
                            .background(lobbyTokens.surface, CircleShape)
                            .border(1.dp, lobbyTokens.border, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowForward,
                            contentDescription = "رجوع",
                            tint = if (lobbyTokens.isBlueGlass) lobbyTokens.primaryDark else Color(0xFF1E3A8A),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Title
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "غرف اليوتيوب",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A)
                        )
                        Text(
                            text = if (publicRooms.isEmpty()) "المشاهدة الجماعية المتزامنة" else "$totalOnlineViewers متصل الآن في الغرف",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF64748B)
                        )
                    }

                    // Top Action Icons (Search + Refresh)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Search icon button
                        IconButton(
                            onClick = { isSearchActive = !isSearchActive },
                            modifier = Modifier
                                .size(34.dp)
                                .background(Color.White, CircleShape)
                                .border(1.dp, Color(0xFFE2E8F0), CircleShape)
                        ) {
                            Icon(
                                imageVector = if (isSearchActive) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "بحث",
                                tint = Color(0xFFDC2626),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Refresh list icon button
                        IconButton(
                            onClick = {
                                refreshRooms()
                                Toast.makeText(context, "تم تحديث الغرف النشطة", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(34.dp)
                                .background(lobbyTokens.surface, CircleShape)
                                .border(1.dp, lobbyTokens.border, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "تحديث",
                                tint = lobbyTokens.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Expandable Search Bar (Matched to active theme)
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
                                    color = lobbyTokens.textSecondary
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = RoundedCornerShape(23.dp),
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, tint = lobbyTokens.primary, modifier = Modifier.size(16.dp))
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = lobbyTokens.textPrimary,
                                unfocusedTextColor = lobbyTokens.textPrimary,
                                focusedContainerColor = lobbyTokens.surface,
                                unfocusedContainerColor = lobbyTokens.pillBg,
                                focusedBorderColor = lobbyTokens.primary,
                                unfocusedBorderColor = lobbyTokens.border,
                                cursorColor = lobbyTokens.primary
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // App Owner / Admin Exclusive Stealth Mode Control Banner
                if (isAppOwner) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isStealthModeActive) Color(0xFF0F172A) else Color(0xFFEFF6FF),
                        border = BorderStroke(1.dp, if (isStealthModeActive) Color(0xFF334155) else Color(0xFFBFDBFE)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (isStealthModeActive) "👻 وضع التخفي مفعّل (دخول مخفي 100% بدون ظهور الاسم)" else "🛡️ مالك التطبيق (تظهر كافة الغرف العامة والخاصة + دخول متخفي)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isStealthModeActive) Color(0xFF38BDF8) else Color(0xFF1E40AF)
                                )
                            }
                            Switch(
                                checked = isStealthModeActive,
                                onCheckedChange = {
                                    isStealthModeActive = it
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                modifier = Modifier.scale(0.8f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // ====================================================
                // 2. ORGANIZED MODERN ACTION CARD (Unified App Blue Theme + Small Compact Buttons)
                // ====================================================
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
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
                                    .background(Color(0xFFEFF6FF))
                                    .border(1.dp, Color(0xFFBFDBFE), RoundedCornerShape(11.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SmartDisplay,
                                    contentDescription = null,
                                    tint = Color(0xFF2563EB),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "المشاهدة الجماعية المتزامنة",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF0F172A)
                                )
                                Text(
                                    text = "أنشئ غرفتك في ثوانٍ أو انضم لأصدقائك بالكود",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF64748B)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onOpenCreateRoom()
                                },
                                shape = RoundedCornerShape(11.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1.1f)
                                    .height(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddCircleOutline,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "إنشاء غرفة",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    joinRoomCodeInput = ""
                                    joinErrorMessage = null
                                    isJoinRoomDialogOpen = true
                                },
                                shape = RoundedCornerShape(11.dp),
                                border = BorderStroke(1.dp, Color(0xFFBFDBFE)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color(0xFFEFF6FF),
                                    contentColor = Color(0xFF1D4ED8)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VpnKey,
                                    contentDescription = null,
                                    tint = Color(0xFF2563EB),
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "دخول بكود",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF1D4ED8),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // ====================================================
                // 3. FILTER TABS: ACTIVE ROOMS VS VISITED ROOMS (الغرف التي تمت زيارتها)
                // ====================================================
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showVisitedRoomsTab = false },
                        shape = RoundedCornerShape(12.dp),
                        color = if (!showVisitedRoomsTab) Color(0xFF2563EB) else Color.White,
                        border = BorderStroke(1.dp, if (!showVisitedRoomsTab) Color(0xFF2563EB) else Color(0xFFE2E8F0)),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(if (!showVisitedRoomsTab) Color.White else Color(0xFFDC2626), CircleShape)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isAppOwner) "كل الغرف (${filteredRooms.size})" else "الغرف النشطة (${filteredRooms.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (!showVisitedRoomsTab) Color.White else Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            refreshVisitedRooms()
                            showVisitedRoomsTab = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (showVisitedRoomsTab) Color(0xFF2563EB) else Color.White,
                        border = BorderStroke(1.dp, if (showVisitedRoomsTab) Color(0xFF2563EB) else Color(0xFFE2E8F0)),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "الغرف التي تمت زيارتها",
                                tint = if (showVisitedRoomsTab) Color.White else Color(0xFF2563EB),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "تمت زيارتها (${filteredVisitedRooms.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (showVisitedRoomsTab) Color.White else Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Online Rooms List, Visited Rooms List, or Empty State
                if (showVisitedRoomsTab) {
                    if (filteredVisitedRooms.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 34.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .background(Color(0xFFEFF6FF), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.History,
                                        contentDescription = null,
                                        tint = Color(0xFF2563EB),
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Text(
                                    text = "لا توجد غرف قمت بزيارتها بعد",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF0F172A)
                                )
                                Text(
                                    text = "عند دخولك إلى أي غرفة يوتيوب، ستُحفظ هنا للوصول السريع مع إمكانية حذفها في أي وقت.",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF64748B),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredVisitedRooms, key = { it.roomId }) { vRoom ->
                                Surface(
                                    onClick = {
                                        YouTubeRoomManager.recordVisitedRoom(
                                            context = context,
                                            roomId = vRoom.roomId,
                                            roomCode = vRoom.roomCode,
                                            title = vRoom.title,
                                            hostName = vRoom.hostName,
                                            hostId = vRoom.hostId,
                                            videoId = vRoom.videoId,
                                            currentVideoTitle = vRoom.currentVideoTitle,
                                            privacyMode = vRoom.privacyMode
                                        )
                                        onEnterRoom(
                                            vRoom.roomId,
                                            vRoom.videoId,
                                            vRoom.title,
                                            vRoom.roomCode,
                                            isAppOwner && isStealthModeActive
                                        )
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color.White,
                                    border = BorderStroke(1.dp, Color(0xFFE2EAFD)),
                                    shadowElevation = 1.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 92.dp, height = 64.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF0F172A)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (vRoom.thumbnailUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = vRoom.thumbnailUrl,
                                                    contentDescription = vRoom.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.History,
                                                    contentDescription = null,
                                                    tint = Color(0xFF94A3B8),
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = vRoom.title,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF0F172A),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "المضيف: ${vRoom.hostName} • ${vRoom.roomCode}",
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF64748B),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (vRoom.currentVideoTitle.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = vRoom.currentVideoTitle,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFF2563EB),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        IconButton(
                                            onClick = {
                                                YouTubeRoomManager.removeVisitedRoom(context, vRoom.roomId)
                                                visitedRooms.removeAll { it.roomId == vRoom.roomId }
                                                Toast.makeText(context, "تم حذف الغرفة من سجل الزيارات", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier
                                                .size(34.dp)
                                                .background(Color(0xFFFEF2F2), CircleShape)
                                                .border(1.dp, Color(0xFFFECACA), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "حذف من الزيارات",
                                                tint = Color(0xFFDC2626),
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (isLoadingRooms) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF2563EB),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                } else if (filteredRooms.isEmpty()) {
                    // Clean Modern Empty State
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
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
                                    .background(Color(0xFFEFF6FF), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SmartDisplay,
                                    contentDescription = null,
                                    tint = Color(0xFF2563EB),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Text(
                                text = "لا توجد غرف عامة نشطة حالياً",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF0F172A)
                            )
                            Text(
                                text = "كن أول من ينشئ غرفة مشاهدة يوتيوب حقيقية وشارك الكود مع أصدقائك للاستمتاع بالمشاهدة الجماعية المتزامنة.",
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF64748B),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredRooms, key = { it.roomId }) { room ->
                            val isMineRoom = room.hostId.equals(currentUserId, ignoreCase = true) ||
                                (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
                            val canDeleteAndEnd = isAppOwner || isMineRoom
                            Surface(
                                onClick = {
                                    YouTubeRoomManager.recordVisitedRoom(context, room)
                                    onEnterRoom(room.roomId, room.videoId, room.title, room.roomCode, isAppOwner && isStealthModeActive)
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, if (room.isInvited) Color(0xFF93C5FD) else Color(0xFFE2EAFD)),
                                shadowElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Room Thumbnail
                                        Box(
                                            modifier = Modifier
                                                .size(width = 112.dp, height = 76.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(Color(0xFF0F172A))
                                        ) {
                                            if (room.thumbnailUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = room.thumbnailUrl,
                                                    contentDescription = room.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.SmartDisplay,
                                                    contentDescription = room.title,
                                                    tint = Color(0xFF64748B),
                                                    modifier = Modifier
                                                        .align(Alignment.Center)
                                                        .size(28.dp)
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .background(Color(0xCCDC2626), RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = "مباشر",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        // Room Details
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = room.title,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF0F172A),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )

                                            Spacer(modifier = Modifier.height(2.dp))

                                            Text(
                                                text = room.currentVideoTitle,
                                                fontSize = 11.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = Color(0xFF64748B),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )

                                            Spacer(modifier = Modifier.height(4.dp))

                                            // Host Info + Stealth badge if owner
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(18.dp)
                                                        .background(room.hostAvatarBg, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = room.hostName.take(1),
                                                        fontSize = 9.sp,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Text(
                                                    text = room.hostName,
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFF475569)
                                                )

                                                if (room.isInvited) {
                                                    Text(
                                                        text = "• 💌 بدعوة خاصة",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFF2563EB)
                                                    )
                                                } else if (room.isFriendRoom) {
                                                    Text(
                                                        text = "• 👥 للأصدقاء",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFF059669)
                                                    )
                                                } else if ((isAppOwner || isMineRoom) && room.privacyMode != RoomPrivacyMode.PUBLIC) {
                                                    Text(
                                                        text = "• 🔒 خاصة",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFFB45309)
                                                    )
                                                }
                                                if (isAppOwner && isStealthModeActive) {
                                                    Text(
                                                        text = "• 👻 متخفي",
                                                        fontSize = 10.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFF0284C7)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 0.8.dp)
                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Bottom Row: Viewers Count + Room Code + Join Icon Button
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Viewers Counter Badge
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFFFEF2F2),
                                            border = BorderStroke(1.dp, Color(0xFFFECACA))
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
                                                    text = "${room.viewersCount} متصل الآن",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFFDC2626)
                                                )
                                            }
                                        }

                                        // Room Code Chip
                                        Surface(
                                            onClick = {
                                                try {
                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = ClipData.newPlainText("كود الغرفة", room.roomCode)
                                                    clipboard.setPrimaryClip(clip)
                                                    Toast.makeText(context, "تم نسخ كود الغرفة (${room.roomCode}) بنجاح!", Toast.LENGTH_SHORT).show()
                                                } catch (_: Exception) {}
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFFF8FAFC),
                                            border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = "نسخ",
                                                    tint = Color(0xFF475569),
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Text(
                                                    text = room.roomCode,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF0F172A)
                                                )
                                            }
                                        }

                                        // Right Action Buttons: Delete & End Room (Admin / Host) + Enter Room
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (canDeleteAndEnd) {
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
                                                onClick = {
                                                    YouTubeRoomManager.recordVisitedRoom(context, room)
                                                    onEnterRoom(room.roomId, room.videoId, room.title, room.roomCode, isAppOwner && isStealthModeActive)
                                                },
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .background(Color(0xFF2563EB), CircleShape)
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

        // Room creation is now handled in dedicated full-screen YouTubeCreateRoomScreen

        // ====================================================
        // 5. JOIN ROOM BY CODE MODAL DIALOG (الانضمام الحقيقي والتحقق الصارم من الكود)
        // ====================================================
        if (isJoinRoomDialogOpen) {
            Dialog(
                onDismissRequest = { if (!isVerifyingJoin) isJoinRoomDialogOpen = false },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
                )
            ) {
                com.almahala.netplay.AppSettingsManager.EnforceSecureDialogWindow()
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "الانضمام إلى غرفة بكود 🔑",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF0F172A)
                            )
                            IconButton(
                                onClick = { isJoinRoomDialogOpen = false },
                                modifier = Modifier.size(30.dp),
                                enabled = !isVerifyingJoin
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                            }
                        }

                        // Room Code Input
                        OutlinedTextField(
                            value = joinRoomCodeInput,
                            onValueChange = {
                                joinRoomCodeInput = it
                                joinErrorMessage = null
                            },
                            label = { Text("كود الغرفة", fontSize = 12.sp, fontFamily = TajawalFontFamily) },
                            placeholder = { Text("أدخل الكود المكون من 6 أرقام (مثال: #YT-492104)", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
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
                                    Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = Color(0xFFDC2626), modifier = Modifier.size(18.dp))
                                }
                            }
                        )

                        // Strict Error Message if code is invalid
                        joinErrorMessage?.let { errMsg ->
                            Text(
                                text = errMsg,
                                color = Color(0xFFDC2626),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily
                            )
                        }

                        // Confirm Join Button (Validates strictly against real database/network)
                        Button(
                            onClick = {
                                val code = joinRoomCodeInput.trim()
                                if (code.isEmpty() && !isAppOwner) {
                                    joinErrorMessage = "يرجى إدخال كود الغرفة"
                                    return@Button
                                }
                                isVerifyingJoin = true
                                joinErrorMessage = null

                                YouTubeRoomManager.joinRealRoomByCode(context, code, forceOwnerBypass = isAppOwner) { result ->
                                    isVerifyingJoin = false
                                    result.onSuccess { matchedRoom ->
                                        isJoinRoomDialogOpen = false
                                        YouTubeRoomManager.recordVisitedRoom(context, matchedRoom)
                                        Toast.makeText(context, "تم الانضمام للغرفة بنجاح! 🎬", Toast.LENGTH_SHORT).show()
                                        onEnterRoom(matchedRoom.roomId, matchedRoom.videoId, matchedRoom.title, matchedRoom.roomCode, isAppOwner && isStealthModeActive)
                                    }.onFailure { error ->
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        joinErrorMessage = error.message ?: "رمز الغرفة غير صحيح أو الغرفة غير موجودة"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                            enabled = !isVerifyingJoin
                        ) {
                            if (isVerifyingJoin) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
                            } else {
                                Text(
                                    text = if (isAppOwner && joinRoomCodeInput.isBlank()) "دخول إجباري كمالك التطبيق" else "انضمام الآن",
                                    fontSize = 13.sp,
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

        // ====================================================
        // 6. CONFIRM DELETE & END ROOM DIALOG (Admin / Host)
        // ====================================================
        roomToDeleteConfirm?.let { targetRoom ->
            Dialog(
                onDismissRequest = { if (!isDeletingRoom) roomToDeleteConfirm = null },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
                )
            ) {
                com.almahala.netplay.AppSettingsManager.EnforceSecureDialogWindow()
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.White,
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
                            Icon(
                                imageVector = Icons.Default.DeleteForever,
                                contentDescription = null,
                                tint = Color(0xFFDC2626),
                                modifier = Modifier.size(25.dp)
                            )
                        }
                        Text(
                            text = "حذف وإنهاء الغرفة نهائياً",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A),
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "هل أنت متأكد من حذف وإنهاء غرفة \"${targetRoom.title}\"؟ سيتم إغلاق الغرفة وإخراج جميع المتصلين فيها فوراً.",
                            fontSize = 12.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF64748B),
                            textAlign = TextAlign.Center
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { roomToDeleteConfirm = null },
                                enabled = !isDeletingRoom,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
                                modifier = Modifier.weight(1f).height(44.dp)
                            ) {
                                Text(
                                    text = "إلغاء",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF334155)
                                )
                            }
                            Button(
                                onClick = {
                                    isDeletingRoom = true
                                    YouTubeRoomManager.deleteRoomAsHostOrOwner(context, targetRoom.roomId) { ok, msg ->
                                        isDeletingRoom = false
                                        roomToDeleteConfirm = null
                                        if (ok) {
                                            publicRooms.removeAll { it.roomId == targetRoom.roomId }
                                            visitedRooms.removeAll { it.roomId == targetRoom.roomId }
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
                                    Text(
                                        text = "حذف وإنهاء",
                                        fontSize = 13.sp,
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
