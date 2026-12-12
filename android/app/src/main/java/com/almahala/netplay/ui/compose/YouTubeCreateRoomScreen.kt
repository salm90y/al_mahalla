package com.almahala.netplay.ui.compose

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.almahala.netplay.network.CloudflareClient

private data class PrivacyOptionUi(
    val mode: RoomPrivacyMode,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

private fun extractCreateRoomVideoId(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.length == 11 && trimmed.matches(Regex("[a-zA-Z0-9_-]{11}"))) {
        return trimmed
    }
    val pattern = Regex("""(?:youtu\.be/|youtube\.com/(?:watch\?(?:.*&)?v=|embed/|v/|shorts/|live/))([a-zA-Z0-9_-]{11})""")
    return pattern.find(trimmed)?.groupValues?.get(1)
}

@Composable
fun YouTubeCreateRoomScreen(
    onBack: () -> Unit,
    onRoomCreated: (PublicYouTubeRoom, Boolean) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val isDark = isAppInDarkTheme()
    val isAdmin = remember { YouTubeRoomManager.isAppOwner(context) }
    val currentUserName = remember { CloudflareClient.getCurrentUsername(context).ifBlank { "مستخدم" } }

    var roomTitle by remember { mutableStateOf("غرفة $currentUserName") }
    var videoUrlInput by remember { mutableStateOf("") }
    var selectedPrivacy by remember(isAdmin) {
        mutableStateOf(if (isAdmin) RoomPrivacyMode.PUBLIC else RoomPrivacyMode.FRIENDS)
    }
    var isCreating by remember { mutableStateOf(false) }
    var isScreenActive by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose {
            isScreenActive = false
        }
    }

    val extractedVideoId = remember(videoUrlInput) {
        extractCreateRoomVideoId(videoUrlInput)
    }

    val allPrivacyOptions = remember {
        listOf(
            PrivacyOptionUi(
                mode = RoomPrivacyMode.PUBLIC,
                title = "عامة للجميع",
                subtitle = "تظهر لجميع المستخدمين — للأدمن فقط",
                icon = Icons.Default.Public
            ),
            PrivacyOptionUi(
                mode = RoomPrivacyMode.FRIENDS,
                title = "خاصة للأصدقاء",
                subtitle = "تظهر للأصدقاء المقبولين لدى صاحب الغرفة",
                icon = Icons.Default.Group
            ),
            PrivacyOptionUi(
                mode = RoomPrivacyMode.INVITE_ONLY,
                title = "بدعوة خاصة",
                subtitle = "بالدعوة فقط",
                icon = Icons.Default.VpnKey
            ),
            PrivacyOptionUi(
                mode = RoomPrivacyMode.ONLY_ME,
                title = "خاصة لي",
                subtitle = "لا تظهر إلا لصاحب الغرفة والأدمن",
                icon = Icons.Default.Lock
            )
        )
    }
    val privacyOptions = remember(isAdmin, allPrivacyOptions) {
        if (isAdmin) allPrivacyOptions else allPrivacyOptions.filter { it.mode == RoomPrivacyMode.FRIENDS }
    }

    // Unified App Theme Tokens (Blue Primary matching Messenger / ChatListScreen + Dark/Light Support)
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
                                text = "إنشاء غرفة يوتيوب",
                                fontSize = 17.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "مشاهدة جماعية متزامنة بجودة عالية",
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
                                imageVector = Icons.Default.SmartDisplay,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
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
                                val initialVideoId = extractedVideoId ?: ""
                                val initialVideoTitle = if (extractedVideoId != null) {
                                    "فيديو يوتيوب مختار"
                                } else {
                                    "بانتظار اختيار فيديو"
                                }
                                YouTubeRoomManager.createRealRoom(
                                    context = appCtx,
                                    title = roomTitle,
                                    privacyMode = selectedPrivacy,
                                    initialVideoId = initialVideoId,
                                    initialVideoTitle = initialVideoTitle
                                ) { result ->
                                    if (!isScreenActive) return@createRealRoom
                                    isCreating = false
                                    result.onSuccess { createdRoom ->
                                        try {
                                            Toast.makeText(
                                                appCtx,
                                                "تم إنشاء الغرفة بنجاح (${createdRoom.roomCode})",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } catch (_: Throwable) {}
                                        try {
                                            onRoomCreated(createdRoom, false)
                                        } catch (_: Throwable) {}
                                    }.onFailure { err ->
                                        try {
                                            Toast.makeText(
                                                appCtx,
                                                err.message ?: "تعذر إنشاء الغرفة",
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
                                    text = "إنشاء وبدء المشاهدة",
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
                // Sleek Unified Summary Banner matching Messenger-Blue Theme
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
                                imageVector = Icons.Default.LiveTv,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "غرفة متزامنة مع الصوت والكاميرا",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "يمكنك دعوة أصدقائك من إعدادات الغرفة بعد الدخول مباشرة.",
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
                                    text = "مثال: سهرة أفلام الأصدقاء",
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

                // Card 2: Privacy Mode (Balanced 2x2 Grid)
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
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = primaryBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "خصوصية الغرفة",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            privacyOptions.chunked(2).forEach { rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Max),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowItems.forEach { option ->
                                        val isSelected = selectedPrivacy == option.mode
                                        Surface(
                                            onClick = {
                                                if (!isCreating) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    selectedPrivacy = option.mode
                                                }
                                            },
                                            shape = RoundedCornerShape(15.dp),
                                            color = if (isSelected) primarySoft else subtleBg,
                                            border = BorderStroke(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) primaryBlue else borderColor
                                            ),
                                            modifier = Modifier
                                                .weight(if (rowItems.size == 1) 2f else 1f)
                                                .fillMaxHeight()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(32.dp)
                                                            .clip(RoundedCornerShape(9.dp))
                                                            .background(
                                                                if (isSelected) primaryBlue else surfaceBg
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = option.icon,
                                                            contentDescription = option.title,
                                                            tint = if (isSelected) Color.White else textSecondary,
                                                            modifier = Modifier.size(17.dp)
                                                        )
                                                    }
                                                    if (isSelected) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = primaryBlue,
                                                            modifier = Modifier.size(17.dp)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = option.title,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isSelected) primaryBlue else textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = option.subtitle,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary,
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
                }

                // Card 3: Optional Initial YouTube Link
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
                                    text = "رابط فيديو البداية (اختياري)",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "ألصق رابط يوتيوب الآن أو ابحث داخل الغرفة لاحقاً",
                                    fontSize = 10.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            }
                        }

                        OutlinedTextField(
                            value = videoUrlInput,
                            onValueChange = { videoUrlInput = it },
                            placeholder = {
                                Text(
                                    text = "https://youtu.be/... أو معرّف الفيديو",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        try {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                            if (clip.isNotBlank()) {
                                                videoUrlInput = clip.trim()
                                            }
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

                        if (extractedVideoId != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = subtleBg,
                                border = BorderStroke(1.dp, primarySoftBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AsyncImage(
                                        model = "https://img.youtube.com/vi/$extractedVideoId/hqdefault.jpg",
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 76.dp, height = 46.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "جاهز للتشغيل عند فتح الغرفة",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = primaryBlue
                                        )
                                        Text(
                                            text = "المعرّف: $extractedVideoId",
                                            fontSize = 11.sp,
                                            color = textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}
