package com.almahala.netplay.ui.compose

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.almahala.netplay.network.CloudflareClient

@Composable
fun M3uCreateRoomScreen(
    onBack: () -> Unit,
    onRoomCreated: (CloudflareClient.M3uRoomItem) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val tokens = appTokens()
    val isDark = tokens.isDark
    val isBlueGlass = tokens.isBlueGlass
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context).ifBlank { "مستخدم" } }

    var roomTitle by remember { mutableStateOf("غرفة $currentUserName الخاصة") }
    var streamUrlInput by remember { mutableStateOf("") }
    var m3uContentInput by remember { mutableStateOf("") }
    var showRawM3uBox by remember { mutableStateOf(false) }
    var showAccountsPicker by remember { mutableStateOf(false) }
    val invitedUserIds = remember { mutableStateListOf<String>() }
    var isCreating by remember { mutableStateOf(false) }
    var isScreenActive by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose { isScreenActive = false }
    }

    val surfaceBg = tokens.surface
    val subtleBg = tokens.surfaceVariant
    val inputContainerBg = if (isBlueGlass) tokens.pillBg else if (isDark) DarkBg else Color(0xFFF4F7FB)
    val borderColor = tokens.border
    val primaryBlue = tokens.primary
    val primarySoft = tokens.primarySoft
    val primarySoftBorder = if (isBlueGlass) tokens.borderStrong else if (isDark) Color(0xFF3B82F6).copy(alpha = 0.55f) else Color(0xFFBFDBFE)
    val textPrimary = tokens.textPrimary
    val textSecondary = tokens.textSecondary
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val parsedCount = remember(m3uContentInput) {
        if (m3uContentInput.isBlank()) 0
        else m3uContentInput.lines().count { it.trim().startsWith("http://", true) || it.trim().startsWith("https://", true) }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isBlueGlass) Brush.verticalGradient(listOf(Color(0xB8EAF4FF), Color.Transparent))
                                else Brush.verticalGradient(listOf(surfaceBg, surfaceBg))
                            )
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            onClick = { if (!isCreating) onBack() },
                            shape = CircleShape,
                            color = if (isBlueGlass) Color(0xECFFFFFF) else subtleBg,
                            border = BorderStroke(1.dp, if (isBlueGlass) Color.White else borderColor),
                            shadowElevation = if (isBlueGlass) 2.dp else 1.dp,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ArrowForward,
                                    contentDescription = "رجوع",
                                    tint = primaryBlue,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "إنشاء غرفة M3U خاصة",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "بث M3U / M3U8 / MP4 / TS متزامن وخاص",
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        BlueGlassHexIconBadge(
                            icon = Icons.Default.PlaylistPlay,
                            size = 38.dp
                        )
                    }
                },
                bottomBar = {
                    val barShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(
                                elevation = if (isBlueGlass) 14.dp else 6.dp,
                                shape = barShape,
                                ambientColor = primaryBlue.copy(alpha = 0.22f),
                                spotColor = primaryBlue.copy(alpha = 0.25f)
                            )
                            .clip(barShape)
                            .background(
                                if (isBlueGlass) Brush.verticalGradient(listOf(Color(0xF5FFFFFF), Color(0xEBEBF4FF)))
                                else Brush.verticalGradient(listOf(surfaceBg, surfaceBg))
                            )
                            .border(1.dp, if (isBlueGlass) Color.White.copy(alpha = 0.92f) else borderColor, barShape)
                            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp + bottomInset)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BlueGlassSecondaryButton(
                                text = "إلغاء",
                                onClick = { if (!isCreating) onBack() },
                                enabled = !isCreating,
                                height = 40.dp,
                                cornerRadius = 12.dp,
                                fontSize = 12.sp,
                                contentColor = textPrimary,
                                modifier = Modifier.weight(0.4f)
                            )

                            BlueGlassPrimaryButton(
                                text = if (isCreating) "جاري الإنشاء..." else "إنشاء ودخول الغرفة",
                                icon = if (isCreating) null else Icons.Default.PlayArrow,
                                loading = isCreating,
                                enabled = !isCreating,
                                height = 40.dp,
                                cornerRadius = 12.dp,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (isCreating) return@BlueGlassPrimaryButton
                                    isCreating = true
                                    try {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } catch (_: Throwable) {}
                                    val appCtx = context.applicationContext
                                    val safeTitle = roomTitle.trim().ifBlank { "غرفة $currentUserName الخاصة" }
                                    CloudflareClient.createM3uRoom(
                                        context = appCtx,
                                        title = safeTitle,
                                        streamUrl = streamUrlInput.trim(),
                                        m3uContent = m3uContentInput.trim(),
                                        invitedUserIds = invitedUserIds.toList()
                                    ) { ok, createdRoom, err ->
                                        if (!isScreenActive) return@createM3uRoom
                                        isCreating = false
                                        if (ok && createdRoom != null) {
                                            try {
                                                Toast.makeText(
                                                    appCtx,
                                                    "تم إنشاء الغرفة الخاصة بنجاح (${createdRoom.roomCode})",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } catch (_: Throwable) {}
                                            onRoomCreated(createdRoom)
                                        } else {
                                            try {
                                                Toast.makeText(
                                                    appCtx,
                                                    err ?: "تعذر إنشاء غرفة M3U الخاصة",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Hero Glass Summary Banner
                    BlueGlassSurfaceCard(
                        cornerRadius = 16.dp,
                        elevation = 3.dp,
                        showCornerWave = true,
                        accentBorder = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "غرفة مشاهدة خاصة ومشفّرة",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "تدعم متصفح الويب المدمج والتقاط روابط M3U8 / MP4 / TS والتشغيل الجماعي.",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            }
                        }
                    }

                    // Card 1: Room Name
                    BlueGlassSectionHeader(title = "هوية الغرفة", icon = Icons.Default.Edit)
                    BlueGlassSurfaceCard(
                        cornerRadius = 22.dp,
                        elevation = 5.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "اسم الغرفة",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            OutlinedTextField(
                                value = roomTitle,
                                onValueChange = { roomTitle = it },
                                placeholder = {
                                    Text(
                                        text = "مثال: سهرة المشاهدة الخاصة",
                                        fontSize = 12.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = primaryBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    if (roomTitle.isNotEmpty() && !isCreating) {
                                        IconButton(onClick = { roomTitle = "" }) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "مسح",
                                                tint = textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                singleLine = true,
                                enabled = !isCreating,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textPrimary,
                                    unfocusedTextColor = textPrimary,
                                    focusedBorderColor = primaryBlue,
                                    unfocusedBorderColor = borderColor,
                                    focusedContainerColor = inputContainerBg,
                                    unfocusedContainerColor = inputContainerBg,
                                    cursorColor = primaryBlue
                                )
                            )
                        }
                    }

                    // Card 2: Invited Accounts
                    BlueGlassSectionHeader(title = "الحسابات المصرح لها", icon = Icons.Default.Shield)
                    BlueGlassSurfaceCard(
                        cornerRadius = 22.dp,
                        elevation = 5.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "الغرفة خاصة بك وبمن تختارهم فقط",
                                    fontSize = 11.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = primarySoft,
                                    border = BorderStroke(0.8.dp, primarySoftBorder.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = if (invitedUserIds.isEmpty()) "لك وحدك" else "${invitedUserIds.size} حساب",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = primaryBlue,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            BlueGlassSecondaryButton(
                                text = if (invitedUserIds.isEmpty()) "إضافة أصدقاء أو حسابات (اختياري)" else "تعديل الحسابات المضافة (${invitedUserIds.size})",
                                icon = Icons.Default.PersonAdd,
                                enabled = !isCreating,
                                height = 44.dp,
                                cornerRadius = 15.dp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (!isCreating) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showAccountsPicker = true
                                    }
                                }
                            )
                        }
                    }

                    // Card 3: Optional Stream URL / M3U Content
                    BlueGlassSectionHeader(title = "رابط البث أو ملف M3U", icon = Icons.Default.Link)
                    BlueGlassSurfaceCard(
                        cornerRadius = 22.dp,
                        elevation = 5.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "اختياري — يمكنك تركه فارغاً واستخدام متصفح الويب داخل الغرفة",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary
                            )

                            OutlinedTextField(
                                value = streamUrlInput,
                                onValueChange = { streamUrlInput = it },
                                placeholder = {
                                    Text(
                                        text = "https://.../stream.m3u8 أو .mp4 أو .m3u",
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.PlaylistPlay,
                                        contentDescription = null,
                                        tint = primaryBlue,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (streamUrlInput.isNotEmpty() && !isCreating) {
                                            IconButton(onClick = { streamUrlInput = "" }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Default.Close, contentDescription = "مسح", tint = textSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                try {
                                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                    if (clip.isNotBlank()) streamUrlInput = clip.trim()
                                                } catch (_: Exception) {}
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ContentPaste,
                                                contentDescription = "لصق",
                                                tint = primaryBlue,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                singleLine = true,
                                enabled = !isCreating,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textPrimary,
                                    unfocusedTextColor = textPrimary,
                                    focusedBorderColor = primaryBlue,
                                    unfocusedBorderColor = borderColor,
                                    focusedContainerColor = inputContainerBg,
                                    unfocusedContainerColor = inputContainerBg,
                                    cursorColor = primaryBlue
                                )
                            )

                            Surface(
                                onClick = { showRawM3uBox = !showRawM3uBox },
                                shape = RoundedCornerShape(14.dp),
                                color = inputContainerBg,
                                border = BorderStroke(1.dp, borderColor),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.EditNote, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = if (parsedCount > 0) "نص قائمة #EXTM3U ($parsedCount قناة)" else "لصق محتوى #EXTM3U مباشرة (اختياري)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = TajawalFontFamily,
                                            color = textPrimary
                                        )
                                    }
                                    Icon(
                                        imageVector = if (showRawM3uBox) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            AnimatedVisibility(visible = showRawM3uBox) {
                                OutlinedTextField(
                                    value = m3uContentInput,
                                    onValueChange = { m3uContentInput = it },
                                    placeholder = {
                                        Text(
                                            text = "#EXTM3U\n#EXTINF:-1, اسم القناة\nhttps://...",
                                            fontSize = 11.5.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = textSecondary
                                        )
                                    },
                                    minLines = 3,
                                    maxLines = 5,
                                    enabled = !isCreating,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary,
                                        unfocusedTextColor = textPrimary,
                                        focusedBorderColor = primaryBlue,
                                        unfocusedBorderColor = borderColor,
                                        focusedContainerColor = inputContainerBg,
                                        unfocusedContainerColor = inputContainerBg,
                                        cursorColor = primaryBlue
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }

    if (showAccountsPicker) {
        RegisteredAccountsPickerDialog(
            initialSelectedIds = invitedUserIds.toList(),
            onDismiss = { showAccountsPicker = false },
            onConfirm = { picked ->
                invitedUserIds.clear()
                invitedUserIds.addAll(picked)
                showAccountsPicker = false
            }
        )
    }
}
