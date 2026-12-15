package com.almahala.netplay.ui.compose

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
    val isDark = isAppInDarkTheme()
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

    // Unified App Theme Tokens (matching YouTubeCreateRoomScreen & ChatListScreen)
    val screenBg = getAppScreenBackground()
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputContainerBg = if (isDark) DarkBg else Color(0xFFF4F7FB)
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.35f) else Color(0xFFEFF6FF)
    val primarySoftBorder = if (isDark) Color(0xFF3B82F6).copy(alpha = 0.55f) else Color(0xFFBFDBFE)
    val textPrimary = if (isDark) DarkTextPrimary else TextPrimary
    val textSecondary = if (isDark) DarkTextSecondary else TextSecondary

    val parsedCount = remember(m3uContentInput) {
        if (m3uContentInput.isBlank()) 0
        else m3uContentInput.lines().count { it.trim().startsWith("http://", true) || it.trim().startsWith("https://", true) }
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
                    shadowElevation = 2.dp,
                    border = BorderStroke(0.6.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            onClick = { if (!isCreating) onBack() },
                            shape = CircleShape,
                            color = subtleBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ArrowForward,
                                    contentDescription = "رجوع",
                                    tint = primaryBlue,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "إنشاء غرفة مشاهدة خاصة (M3U)",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "بث M3U / M3U8 / MP4 / TS متزامن وخاص",
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF1D4ED8), Color(0xFF2563EB), Color(0xFF0EA5E9))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlaylistPlay,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            },
            bottomBar = {
                Surface(
                    color = surfaceBg,
                    shadowElevation = 6.dp,
                    border = BorderStroke(0.75.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { if (!isCreating) onBack() },
                            enabled = !isCreating,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, borderColor),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = subtleBg,
                                contentColor = textPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(0.45f)
                                .height(40.dp)
                        ) {
                            Text(
                                text = "إلغاء",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = {
                                if (isCreating) return@Button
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
                            },
                            enabled = !isCreating,
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryBlue,
                                disabledContainerColor = primaryBlue.copy(alpha = 0.6f)
                            )
                        ) {
                            if (isCreating) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "جاري الإنشاء...",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "إنشاء ودخول الغرفة",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Summary Banner Card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = primarySoft,
                    border = BorderStroke(1.dp, primarySoftBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(primaryBlue),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "غرفة مشاهدة خاصة ومشفّرة",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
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
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 1.dp,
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
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(primarySoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "اسم الغرفة",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                        }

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
                            shape = RoundedCornerShape(14.dp),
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

                // Card 2: Invited Accounts (Privacy Control)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = primaryBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "الحسابات المصرح لها",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    Text(
                                        text = "الغرفة خاصة بك وبمن تختارهم فقط",
                                        fontSize = 10.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textSecondary
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = primarySoft
                            ) {
                                Text(
                                    text = if (invitedUserIds.isEmpty()) "لك وحدك" else "${invitedUserIds.size} حساب",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = primaryBlue,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (!isCreating) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showAccountsPicker = true
                                }
                            },
                            enabled = !isCreating,
                            shape = RoundedCornerShape(13.dp),
                            border = BorderStroke(1.dp, primarySoftBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = subtleBg,
                                contentColor = primaryBlue
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PersonAdd,
                                contentDescription = null,
                                tint = primaryBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (invitedUserIds.isEmpty()) "إضافة أصدقاء أو حسابات للغرفة (اختياري)" else "تعديل الحسابات المضافة (${invitedUserIds.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = primaryBlue
                            )
                        }
                    }
                }

                // Card 3: Optional Stream URL / M3U Content
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = 1.dp,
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
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(primarySoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Link,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "رابط البث أو ملف M3U (اختياري)",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "يمكنك تركه فارغاً واستخدام متصفح الويب داخل الغرفة",
                                    fontSize = 10.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            }
                        }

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
                            shape = RoundedCornerShape(14.dp),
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
                            shape = RoundedCornerShape(11.dp),
                            color = subtleBg,
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.EditNote, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(17.dp))
                                    Text(
                                        text = if (parsedCount > 0) "نص قائمة #EXTM3U ($parsedCount قناة)" else "لصق محتوى #EXTM3U مباشرة (اختياري)",
                                        fontSize = 11.5.sp,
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
                                shape = RoundedCornerShape(14.dp),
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

                Spacer(modifier = Modifier.height(8.dp))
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
