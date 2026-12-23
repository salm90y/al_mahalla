package com.almahala.netplay.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.network.CloudflareClient

// ----------------------------------------------------
// MAIN COMPOSABLE: Ps1GamesLobbyScreen
// Exact design & theme parity with TvChannelsLobbyScreen + Create Room UI
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Ps1GamesLobbyScreen(
    onBack: () -> Unit,
    onEnterRoom: (roomId: String, roomTitle: String, roomCode: String, platform: String, isStealth: Boolean) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val isDark = isAppInDarkTheme()

    val lobbyTokens = appTokens()
    val surfaceBg = lobbyTokens.surface
    val subtleBg = lobbyTokens.surfaceVariant
    val borderColor = lobbyTokens.border
    val cardBorderColor = if (lobbyTokens.isBlueGlass) lobbyTokens.border else if (isDark) DarkBorder else Color(0xFFE2EAFD)
    val primaryBlue = lobbyTokens.primary
    val primarySoft = lobbyTokens.primarySoft
    val textPrimary = lobbyTokens.textPrimary
    val textSecondary = lobbyTokens.textSecondary

    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context).ifBlank { "لاعب المحلة" } }

    val localView = LocalView.current
    DisposableEffect(Unit) {
        val prevSound = localView.isSoundEffectsEnabled
        localView.isSoundEffectsEnabled = false
        onDispose { localView.isSoundEffectsEnabled = prevSound }
    }

    val isAppOwner = remember { TvChannelsRoomManager.isAppOwner(context) }
    var isStealthModeActive by remember { mutableStateOf(false) }

    val emulators = remember { mutableStateListOf<EmulatorPlatform>().apply { addAll(Ps1GamesManager.getCachedEmulators(context)) } }
    val publicRooms = remember { mutableStateListOf<Ps1RoomItem>() }
    var roomToDeleteConfirm by remember { mutableStateOf<Ps1RoomItem?>(null) }
    var isDeletingRoom by remember { mutableStateOf(false) }
    var isLoadingRooms by remember { mutableStateOf(true) }

    var isCreateRoomDialogOpen by remember { mutableStateOf(false) }
    var newRoomTitle by remember { mutableStateOf("") }
    var newRoomPlatform by remember { mutableStateOf("ps1") }
    var newRoomPrivacy by remember { mutableStateOf(RoomPrivacyMode.PUBLIC) }
    var isCreatingRoom by remember { mutableStateOf(false) }
    var createErrorMessage by remember { mutableStateOf<String?>(null) }

    var isJoinRoomDialogOpen by remember { mutableStateOf(false) }
    var isVerifyingJoin by remember { mutableStateOf(false) }
    var joinErrorMessage by remember { mutableStateOf<String?>(null) }
    var joinRoomCodeInput by remember { mutableStateOf("") }

    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }

    fun isVisible(room: Ps1RoomItem): Boolean {
        if (isAppOwner) return true
        val isMine = (currentUserId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true)) ||
            (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
        return room.privacyMode == RoomPrivacyMode.PUBLIC || isMine
    }

    fun refreshRooms() {
        isLoadingRooms = true
        try {
            Ps1GamesManager.fetchEmulators(context) { list ->
                if (list.isNotEmpty()) {
                    emulators.clear()
                    emulators.addAll(list)
                }
            }
            Ps1GamesManager.fetchRooms(context) { rooms ->
                val local = Ps1GamesManager.loadRoomsLocally(context)
                val combined = (rooms + local)
                    .distinctBy { it.roomId }
                    .filter { isVisible(it) }
                    .sortedByDescending { it.createdAt }
                publicRooms.clear()
                publicRooms.addAll(combined)
                isLoadingRooms = false
            }
        } catch (_: Throwable) {
            isLoadingRooms = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { refreshRooms() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshRooms()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filteredRooms = remember(searchQuery, publicRooms.toList()) {
        val q = searchQuery.trim()
        if (q.isEmpty()) publicRooms.toList()
        else publicRooms.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.currentGameTitle.contains(q, ignoreCase = true) ||
                it.hostName.contains(q, ignoreCase = true) ||
                it.roomCode.contains(q, ignoreCase = true) ||
                it.platform.contains(q, ignoreCase = true)
        }
    }

    val totalOnlinePlayers = remember(publicRooms.toList()) {
        publicRooms.sumOf { it.membersCount }
    }

    fun platformShortName(platformId: String): String {
        return emulators.firstOrNull { it.id.equals(platformId, true) }?.shortName
            ?: platformId.uppercase().ifBlank { "PS1" }
    }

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
                // 1. TOP HEADER (exact match with TvChannelsLobbyScreen)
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
                            text = "غرف الألعاب والمنصات",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = if (publicRooms.isEmpty()) "بلايستيشن 1 • سيجا • سوبر نينتندو" else "$totalOnlinePlayers لاعب متصل الآن",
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
                                Toast.makeText(context, "تم تحديث غرف الألعاب", Toast.LENGTH_SHORT).show()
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

                // Expandable Search Bar
                AnimatedVisibility(visible = isSearchActive) {
                    Column {
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    "ابحث باسم الغرفة أو الكود أو المنصة...",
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

                // App Owner Stealth Banner
                if (isAppOwner) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isStealthModeActive) Color(0xFF0F172A) else primarySoft,
                        border = BorderStroke(1.dp, if (isStealthModeActive) Color(0xFF334155) else primaryBlue.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isStealthModeActive) "👻 وضع التخفي مفعّل (دخول مخفي 100%)" else "🛡️ مالك التطبيق (تظهر كافة الغرف + دخول متخفي)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isStealthModeActive) Color(0xFF38BDF8) else (if (isDark) Color(0xFF93C5FD) else Color(0xFF1E40AF)),
                                modifier = Modifier.weight(1f)
                            )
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

                // 2. ACTION CARD: Create Game Room + Join by Code
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                                    imageVector = Icons.Default.SportsEsports,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "منصة غرف الألعاب الجماعية",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "أنشئ غرفة خاصة أو عامة للعب مع أصدقائك بدردشة وصوت وكاميرا مباشرة",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BlueGlassPrimaryButton(
                                text = "إنشاء غرفة ألعاب",
                                icon = Icons.Default.AddCircleOutline,
                                height = 44.dp,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    newRoomTitle = ""
                                    newRoomPlatform = emulators.firstOrNull()?.id ?: "ps1"
                                    newRoomPrivacy = RoomPrivacyMode.PUBLIC
                                    createErrorMessage = null
                                    isCreateRoomDialogOpen = true
                                }
                            )

                            BlueGlassSecondaryButton(
                                text = "دخول بكود",
                                icon = Icons.Default.VpnKey,
                                height = 44.dp,
                                cornerRadius = 15.dp,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(0.75f),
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

                // Quick Default Arcade Room Entry Card (Always ready for solo play)
                Surface(
                    onClick = {
                        onEnterRoom("ps1_main_arcade", "غرفة ألعاب المحلة الرئيسية", "#PS1-ARCADE", "ps1", isAppOwner && isStealthModeActive)
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(listOf(Color(0xFF1D4ED8), Color(0xFF1E3A8A))),
                                RoundedCornerShape(16.dp)
                            )
                            .border(0.9.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Gamepad, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Column {
                                Text(
                                    text = "دخول سريع لمنصة الألعاب",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                                Text(
                                    text = "العب فوراً من مكتبة الألعاب المحملة أو متجر الألعاب",
                                    fontSize = 10.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }
                        Icon(Icons.Default.ArrowBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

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
                            text = if (isAppOwner) "كل غرف الألعاب (${filteredRooms.size})" else "الغرف النشطة (${filteredRooms.size})",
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
                            text = "$totalOnlinePlayers لاعب",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = primaryBlue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (isLoadingRooms) {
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
                            .padding(top = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp, horizontal = 24.dp),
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
                                    imageVector = Icons.Default.SportsEsports,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Text(
                                text = "لا توجد غرف ألعاب مفتوحة حالياً",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "اضغط على «إنشاء غرفة ألعاب» بالأعلى لفتح غرفة جديدة ودعوة أصدقائك.",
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
                        items(filteredRooms, key = { room -> "${room.roomId}_${room.roomCode}" }) { room ->
                            val isMineRoom = (currentUserId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true)) ||
                                (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
                            val canDeleteAndEnd = isAppOwner || isMineRoom
                            val badgeLabel = platformShortName(room.platform)

                            Surface(
                                onClick = {
                                    onEnterRoom(room.roomId, room.title, room.roomCode, room.platform, isAppOwner && isStealthModeActive)
                                },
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
                                                .size(width = 108.dp, height = 74.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(
                                                    Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E3A8A)))
                                                )
                                        ) {
                                            if (room.coverUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = room.coverUrl,
                                                    contentDescription = room.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.SportsEsports,
                                                    contentDescription = null,
                                                    tint = Color(0xFF60A5FA),
                                                    modifier = Modifier
                                                        .align(Alignment.Center)
                                                        .size(28.dp)
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .background(Color(0xCC2563EB), RoundedCornerShape(5.dp))
                                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = badgeLabel,
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = room.title,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = room.currentGameTitle.ifBlank { "منصة $badgeLabel • لعب مباشر" },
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
                                                        text = room.hostName.take(1).ifBlank { "ل" },
                                                        fontSize = 9.sp,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Text(
                                                    text = room.hostName,
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary
                                                )
                                                if (room.privacyMode == RoomPrivacyMode.FRIENDS) {
                                                    Text(
                                                        text = "• للأصدقاء",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFF059669)
                                                    )
                                                } else if (room.privacyMode == RoomPrivacyMode.INVITE_ONLY || room.privacyMode == RoomPrivacyMode.ONLY_ME) {
                                                    Text(
                                                        text = "• خاصة",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = Color(0xFFB45309)
                                                    )
                                                }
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
                                            color = if (isDark) Color(0xFF064E3B).copy(alpha = 0.3f) else Color(0xFFECFDF5),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF047857) else Color(0xFFA7F3D0))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .background(Color(0xFF10B981), CircleShape)
                                                )
                                                Text(
                                                    text = "${room.membersCount} متصل الآن",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) Color(0xFF6EE7B7) else Color(0xFF059669)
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
                                                        .background(if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.3f) else Color(0xFFFEF2F2), CircleShape)
                                                        .border(1.dp, if (isDark) Color(0xFF991B1B) else Color(0xFFFECACA), CircleShape)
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
                                                    onEnterRoom(room.roomId, room.title, room.roomCode, room.platform, isAppOwner && isStealthModeActive)
                                                },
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

            // CREATE GAME ROOM DIALOG
            if (isCreateRoomDialogOpen) {
                Dialog(
                    onDismissRequest = { if (!isCreatingRoom) isCreateRoomDialogOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "إنشاء غرفة ألعاب جديدة 🎮",
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    IconButton(
                                        onClick = { isCreateRoomDialogOpen = false },
                                        enabled = !isCreatingRoom,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = textSecondary, modifier = Modifier.size(18.dp))
                                    }
                                }

                                OutlinedTextField(
                                    value = newRoomTitle,
                                    onValueChange = {
                                        newRoomTitle = it
                                        createErrorMessage = null
                                    },
                                    label = { Text("اسم الغرفة", fontSize = 12.sp, fontFamily = TajawalFontFamily) },
                                    placeholder = { Text("مثال: تحدي بيبسي مان أو سونيك مع الشباب", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    singleLine = true,
                                    enabled = !isCreatingRoom,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary,
                                        unfocusedTextColor = textPrimary,
                                        focusedBorderColor = primaryBlue,
                                        unfocusedBorderColor = borderColor
                                    )
                                )

                                // Console / Emulator Platform Picker
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "اختر منصة المحاكي",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(emulators, key = { it.id }) { emu ->
                                            val selected = newRoomPlatform.equals(emu.id, true)
                                            Surface(
                                                onClick = { newRoomPlatform = emu.id },
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (selected) primaryBlue else subtleBg,
                                                border = BorderStroke(1.dp, if (selected) primaryBlue else borderColor)
                                            ) {
                                                Text(
                                                    text = emu.shortName,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (selected) Color.White else textPrimary,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                // Privacy Selector
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "خصوصية الغرفة",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val options = listOf(
                                            RoomPrivacyMode.PUBLIC to "عامة",
                                            RoomPrivacyMode.FRIENDS to "للأصدقاء",
                                            RoomPrivacyMode.INVITE_ONLY to "خاصة بالكود"
                                        )
                                        options.forEach { (mode, label) ->
                                            val isSelected = newRoomPrivacy == mode
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isSelected) primaryBlue else subtleBg,
                                                border = BorderStroke(1.dp, if (isSelected) primaryBlue else borderColor),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { newRoomPrivacy = mode }
                                            ) {
                                                Text(
                                                    text = label,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isSelected) Color.White else textPrimary,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                createErrorMessage?.let { err ->
                                    Text(
                                        text = err,
                                        color = Color(0xFFDC2626),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily
                                    )
                                }

                                Button(
                                    onClick = {
                                        val clean = newRoomTitle.trim()
                                        if (clean.isEmpty()) {
                                            createErrorMessage = "يرجى إدخال اسم الغرفة أولاً"
                                            return@Button
                                        }
                                        isCreatingRoom = true
                                        createErrorMessage = null
                                        Ps1GamesManager.createRoom(
                                            context = context,
                                            title = clean,
                                            platform = newRoomPlatform,
                                            privacyMode = newRoomPrivacy,
                                            callback = { ok, created, err ->
                                                isCreatingRoom = false
                                                if (ok && created != null) {
                                                    isCreateRoomDialogOpen = false
                                                    publicRooms.add(0, created)
                                                    Toast.makeText(context, "تم إنشاء الغرفة بنجاح (${created.roomCode})", Toast.LENGTH_SHORT).show()
                                                    onEnterRoom(created.roomId, created.title, created.roomCode, created.platform, false)
                                                } else {
                                                    createErrorMessage = err ?: "تعذر إنشاء الغرفة"
                                                }
                                            }
                                        )
                                    },
                                    enabled = !isCreatingRoom,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    if (isCreatingRoom) {
                                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                                    } else {
                                        Text(
                                            text = "إنشاء والدخول للغرفة",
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

            // JOIN BY CODE DIALOG
            if (isJoinRoomDialogOpen) {
                Dialog(
                    onDismissRequest = { if (!isVerifyingJoin) isJoinRoomDialogOpen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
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
                                        text = "الانضمام إلى غرفة ألعاب بكود 🔑",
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
                                    placeholder = { Text("مثال: #GM-1234", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    singleLine = true,
                                    isError = joinErrorMessage != null,
                                    enabled = !isVerifyingJoin,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary,
                                        unfocusedTextColor = textPrimary,
                                        focusedBorderColor = primaryBlue,
                                        unfocusedBorderColor = borderColor
                                    ),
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
                                        Ps1GamesManager.verifyRoomByCode(
                                            context = context,
                                            inputCode = code,
                                            onFound = { matched ->
                                                isVerifyingJoin = false
                                                isJoinRoomDialogOpen = false
                                                Toast.makeText(context, "تم الانضمام للغرفة بنجاح! 🎮", Toast.LENGTH_SHORT).show()
                                                onEnterRoom(matched.roomId, matched.title, matched.roomCode, matched.platform, isAppOwner && isStealthModeActive)
                                            },
                                            onError = { msg ->
                                                isVerifyingJoin = false
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                joinErrorMessage = msg
                                            }
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                                    enabled = !isVerifyingJoin
                                ) {
                                    if (isVerifyingJoin) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
                                    } else {
                                        Text(
                                            text = "انضمام الآن",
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

            // CONFIRM DELETE ROOM DIALOG
            roomToDeleteConfirm?.let { targetRoom ->
                Dialog(
                    onDismissRequest = { if (!isDeletingRoom) roomToDeleteConfirm = null },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { roomToDeleteConfirm = null },
                                        enabled = !isDeletingRoom,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, borderColor),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text(
                                            text = "إلغاء",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            isDeletingRoom = true
                                            Ps1GamesManager.deleteRoom(context, targetRoom.roomId) { ok, msg ->
                                                isDeletingRoom = false
                                                roomToDeleteConfirm = null
                                                if (ok) publicRooms.removeAll { it.roomId == targetRoom.roomId }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                if (ok) refreshRooms()
                                            }
                                        },
                                        enabled = !isDeletingRoom,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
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
    }
}
