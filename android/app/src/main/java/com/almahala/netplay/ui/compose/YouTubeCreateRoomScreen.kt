package com.almahala.netplay.ui.compose

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
    val tokens = appTokens()
    val isDark = tokens.isDark
    val isBlueGlass = tokens.isBlueGlass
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
                                text = "إنشاء غرفة يوتيوب",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "مشاهدة جماعية متزامنة بجودة عالية",
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        BlueGlassHexIconBadge(
                            icon = Icons.Default.SmartDisplay,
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
                                text = if (isCreating) "جاري الإنشاء..." else "إنشاء وبدء المشاهدة",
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
                                    imageVector = Icons.Default.LiveTv,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "غرفة متزامنة مع الصوت والكاميرا",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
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
                                        text = "مثال: سهرة أفلام الأصدقاء",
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

                    // Card 2: Privacy Mode (Balanced 2x2 Grid)
                    BlueGlassSectionHeader(title = "خصوصية الغرفة", icon = Icons.Default.Shield)
                    BlueGlassSurfaceCard(
                        cornerRadius = 22.dp,
                        elevation = 5.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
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
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (isSelected) primarySoft else inputContainerBg,
                                            border = BorderStroke(
                                                width = if (isSelected) 1.6.dp else 1.dp,
                                                color = if (isSelected) primaryBlue else borderColor
                                            ),
                                            shadowElevation = if (isSelected && isBlueGlass) 4.dp else 0.dp,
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
                                                            .size(34.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(
                                                                if (isSelected) {
                                                                    Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark))
                                                                } else {
                                                                    Brush.linearGradient(listOf(tokens.surfaceSolid, tokens.surfaceSolid))
                                                                }
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = option.icon,
                                                            contentDescription = option.title,
                                                            tint = if (isSelected) Color.White else textSecondary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                    if (isSelected) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = primaryBlue,
                                                            modifier = Modifier.size(18.dp)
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
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Card 3: Optional Initial YouTube Link
                    BlueGlassSectionHeader(title = "فيديو البداية (اختياري)", icon = Icons.Default.Link)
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
                                text = "ألصق رابط يوتيوب الآن أو ابحث داخل الغرفة لاحقاً",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = textSecondary
                            )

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
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.PlayCircleOutline,
                                        contentDescription = null,
                                        tint = primaryBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (videoUrlInput.isNotEmpty() && !isCreating) {
                                            IconButton(onClick = { videoUrlInput = "" }, modifier = Modifier.size(32.dp)) {
                                                Icon(Icons.Default.Close, contentDescription = "مسح", tint = textSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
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

                            if (extractedVideoId != null) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = primarySoft.copy(alpha = 0.7f),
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
                                                .size(width = 80.dp, height = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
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
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = primaryBlue,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }
}
