package com.almahala.netplay.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.*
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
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
// MAIN COMPOSABLE: TvChannelsLobbyScreen
// Strict parity with YouTubeLobbyScreen + NO user room creation
// ----------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvChannelsLobbyScreen(
    onBack: () -> Unit,
    onEnterRoom: (roomId: String, streamUrl: String, roomTitle: String, roomCode: String, isStealth: Boolean) -> Unit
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
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context) }

    val localView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        val prevSound = localView.isSoundEffectsEnabled
        localView.isSoundEffectsEnabled = false
        onDispose { localView.isSoundEffectsEnabled = prevSound }
    }

    val isAppOwner = remember { TvChannelsRoomManager.isAppOwner(context) }
    var isStealthModeActive by remember { mutableStateOf(false) }

    val publicRooms = remember { mutableStateListOf<PublicTvRoom>() }
    var roomToDeleteConfirm by remember { mutableStateOf<PublicTvRoom?>(null) }
    var isDeletingRoom by remember { mutableStateOf(false) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    var isDeletingAll by remember { mutableStateOf(false) }
    var isLoadingRooms by remember { mutableStateOf(true) }

    var isJoinRoomDialogOpen by remember { mutableStateOf(false) }
    var isVerifyingJoin by remember { mutableStateOf(false) }
    var joinErrorMessage by remember { mutableStateOf<String?>(null) }
    var joinRoomCodeInput by remember { mutableStateOf("") }

    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }

    fun isVisible(room: PublicTvRoom): Boolean {
        if (isAppOwner) return true
        val isMine = (currentUserId.isNotBlank() && room.hostId.equals(currentUserId, ignoreCase = true)) ||
            (currentUserName.isNotBlank() && room.hostName.equals(currentUserName, ignoreCase = true))
        return room.privacyMode == RoomPrivacyMode.PUBLIC || room.isInvited || room.isFriendRoom || isMine
    }

    fun refreshRooms() {
        isLoadingRooms = true
        try {
            TvChannelsRoomManager.fetchRealPublicRooms(context) { rooms ->
                try {
                    val combined = rooms.mapIndexed { index, r ->
                        if (r.roomId.isBlank()) r.copy(roomId = "tv_room_${index}_${r.roomCode}") else r
                    }.distinctBy { it.roomId }.filter { isVisible(it) }
                    publicRooms.clear()
                    publicRooms.addAll(combined)
                } catch (_: Throwable) {}
                isLoadingRooms = false
            }
        } catch (_: Throwable) {
            isLoadingRooms = false
        }
    }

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

    val filteredRooms = remember(searchQuery, publicRooms.toList()) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            publicRooms.toList()
        } else {
            publicRooms.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.currentChannelTitle.contains(q, ignoreCase = true) ||
                    it.hostName.contains(q, ignoreCase = true) ||
                    it.roomCode.contains(q, ignoreCase = true)
            }
        }
    }

    val totalOnlineViewers = remember(publicRooms.toList()) {
        publicRooms.sumOf { it.viewersCount }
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
                // 1. TOP HEADER
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(32.dp)
                            .background(surfaceBg, CircleShape)
                            .border(1.dp, borderColor, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowForward,
                            contentDescription = "رجوع",
                            tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "غرف القنوات التلفزيونية",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = if (publicRooms.isEmpty()) "بث فضائي متزامن ومباشر" else "$totalOnlineViewers متصل الآن في القنوات",
                            fontSize = 9.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = textSecondary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isAppOwner && publicRooms.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showDeleteAllConfirm = true
                                },
                                modifier = Modifier
                                    .size(31.dp)
                                    .background(if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.35f) else Color(0xFFFEF2F2), CircleShape)
                                    .border(1.dp, if (isDark) Color(0xFF991B1B) else Color(0xFFFECACA), CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "حذف الكل",
                                    tint = Color(0xFFDC2626),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = { isSearchActive = !isSearchActive },
                            modifier = Modifier
                                .size(31.dp)
                                .background(surfaceBg, CircleShape)
                                .border(1.dp, borderColor, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (isSearchActive) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "بحث",
                                tint = primaryBlue,
                                modifier = Modifier.size(15.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                refreshRooms()
                                Toast.makeText(context, "تم تحديث الغرف النشطة", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(31.dp)
                                .background(surfaceBg, CircleShape)
                                .border(1.dp, borderColor, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "تحديث",
                                tint = primaryBlue,
                                modifier = Modifier.size(15.dp)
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
                                    "ابحث برمز الغرفة أو اسم القناة أو المضيف...",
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
                                text = if (isStealthModeActive) "👻 وضع التخفي مفعّل (دخول مخفي 100% بدون ظهور الاسم)" else "🛡️ مالك التطبيق (تظهر كافة الغرف العامة والخاصة + دخول متخفي)",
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

                // 2. ORGANIZED ACTION CARD (Join by Code — NO room creation)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(primarySoft)
                                    .border(1.dp, primaryBlue.copy(alpha = 0.3f), RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tv,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "البث الفضائي والرياضي المتزامن",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "شاهد القنوات المضافة من الإدارة مع أصدقائك أو ادخل مباشرة بكود الغرفة",
                                    fontSize = 10.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary,
                                    lineHeight = 13.sp
                                )
                            }
                        }

                        BlueGlassSecondaryButton(
                            text = "دخول بكود الغرفة (#TV-)",
                            icon = Icons.Default.VpnKey,
                            height = 36.dp,
                            cornerRadius = 11.dp,
                            fontSize = 11.5.sp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                joinRoomCodeInput = ""
                                joinErrorMessage = null
                                isJoinRoomDialogOpen = true
                            }
                        )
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
                            text = if (isAppOwner) "كل غرف القنوات (${filteredRooms.size})" else "الغرف النشطة (${filteredRooms.size})",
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
                            text = "$totalOnlineViewers متصل",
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
                                    imageVector = Icons.Default.Tv,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Text(
                                text = "لا توجد غرف قنوات متاحة حالياً",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "تُضاف غرف القنوات الفضائية وملفات M3U من تطبيق الإدارة، أو يمكنك الدخول عبر كود الغرفة.",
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

                            Surface(
                                onClick = {
                                    onEnterRoom(room.roomId, room.streamUrl, room.title, room.roomCode, isAppOwner && isStealthModeActive)
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = surfaceBg,
                                border = BorderStroke(1.dp, if (room.isInvited) Color(0xFF93C5FD) else cardBorderColor),
                                shadowElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 102.dp, height = 68.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF0F172A))
                                        ) {
                                            if (room.logoUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = room.logoUrl,
                                                    contentDescription = room.currentChannelTitle,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.Tv,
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

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = room.title,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = room.currentChannelTitle,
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
                                                        .background(room.hostAvatarBg, CircleShape),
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
                                                    text = room.hostName,
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary
                                                )
                                                if (room.isInvited) {
                                                    Text(
                                                        text = "• 💌 بدعوة خاصة",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = primaryBlue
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
                                                    text = "${room.viewersCount} متصل الآن",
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
                                                        .size(30.dp)
                                                        .background(if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.3f) else Color(0xFFFEF2F2), CircleShape)
                                                        .border(1.dp, if (isDark) Color(0xFF991B1B) else Color(0xFFFECACA), CircleShape)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DeleteForever,
                                                        contentDescription = "حذف وإنهاء الغرفة",
                                                        tint = Color(0xFFDC2626),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }

                                            IconButton(
                                                onClick = {
                                                    onEnterRoom(room.roomId, room.streamUrl, room.title, room.roomCode, isAppOwner && isStealthModeActive)
                                                },
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .background(primaryBlue, CircleShape)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ArrowBack,
                                                    contentDescription = "دخول الغرفة",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(15.dp)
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
                                    text = "الانضمام إلى غرفة قنوات بكود 🔑",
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
                                placeholder = { Text("مثال: #TV-SPORTS أو #TV-1234", fontSize = 11.sp, fontFamily = TajawalFontFamily) },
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
                                    TvChannelsRoomManager.verifyRoomByCode(
                                        context = context,
                                        inputCode = code,
                                        onFound = { matched ->
                                            isVerifyingJoin = false
                                            isJoinRoomDialogOpen = false
                                            Toast.makeText(context, "تم الانضمام للغرفة بنجاح! 📺", Toast.LENGTH_SHORT).show()
                                            onEnterRoom(
                                                matched.roomId,
                                                matched.streamUrl,
                                                matched.title,
                                                matched.roomCode,
                                                isAppOwner && isStealthModeActive
                                            )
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

            // CONFIRM DELETE & END ROOM DIALOG (Admin / Host)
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
                                text = "هل أنت متأكد من حذف وإنهاء غرفة \"${targetRoom.title}\"؟ سيتم إغلاقها وإخراج جميع المتصلين فيها فوراً.",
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
                                        publicRooms.removeAll { it.roomId == targetRoom.roomId }
                                        TvChannelsRoomManager.deleteRoom(context, targetRoom.roomId) { _, msg ->
                                            isDeletingRoom = false
                                            roomToDeleteConfirm = null
                                            publicRooms.removeAll { it.roomId == targetRoom.roomId }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            refreshRooms()
                                        }
                                    },
                                    enabled = !isDeletingRoom,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    if (isDeletingRoom) {
                                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    } else {
                                        Text(
                                            text = "حذف وإنهاء",
                                            fontSize = 12.5.sp,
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

            // CONFIRM DELETE ALL ROOMS DIALOG (App Owner)
            if (showDeleteAllConfirm) {
                Dialog(
                    onDismissRequest = { if (!isDeletingAll) showDeleteAllConfirm = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = surfaceBg,
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .padding(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .background(Color(0xFFFEF2F2), CircleShape)
                                    .border(1.dp, Color(0xFFFECACA), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = Color(0xFFDC2626),
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                            Text(
                                text = "حذف جميع غرف القنوات نهائياً",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "سيتم حذف وإغلاق جميع غرف القنوات التلفزيونية المنشأة مسبقاً من الخادم ومن جميع الأجهزة.",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                textAlign = TextAlign.Center
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showDeleteAllConfirm = false },
                                    enabled = !isDeletingAll,
                                    shape = RoundedCornerShape(11.dp),
                                    border = BorderStroke(1.dp, borderColor),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    Text(
                                        text = "إلغاء",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                }
                                Button(
                                    onClick = {
                                        isDeletingAll = true
                                        publicRooms.clear()
                                        TvChannelsRoomManager.deleteAllRoomsAsOwner(context) { _, msg ->
                                            isDeletingAll = false
                                            showDeleteAllConfirm = false
                                            publicRooms.clear()
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            refreshRooms()
                                        }
                                    },
                                    enabled = !isDeletingAll,
                                    shape = RoundedCornerShape(11.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    if (isDeletingAll) {
                                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    } else {
                                        Text(
                                            text = "حذف الكل",
                                            fontSize = 12.5.sp,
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
