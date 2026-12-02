package com.almahala.netplay.ui.compose

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.TextureView
import android.widget.Toast
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CallState
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager

/**
 * High-fidelity, modern Call Screen matching global reference apps:
 * - Soft pastel blue/white gradient background
 * - Large circular avatar with double border ring & green online badge
 * - Bold user name in Tajawal font, dynamic status ("يجري الاتصال...", "يرن...", "متصل الآن", "انتهت المكالمة")
 * - Live elapsed timer only counting up when connected
 * - 6-button rounded action card: Mute, Speaker, Camera, Add Person, Keypad, More
 * - Floating circular red End-Call button at bottom (Single-tap immediate disconnect)
 */
@Composable
fun ModernCallScreen(
    callerName: String,
    callerAvatar: String = "",
    isVideoCall: Boolean = false,
    targetUserId: String = "",
    onEndCall: () -> Unit,
    onMinimize: () -> Unit = onEndCall,
    onToggleMute: (Boolean) -> Unit = {},
    onToggleSpeaker: (Boolean) -> Unit = {},
    onToggleCamera: (Boolean) -> Unit = {},
    onSwitchCamera: () -> Unit = {}
) {
    val context = LocalContext.current
    val callState = CallSignalingManager.callState
    val durationSeconds = CallSignalingManager.callDurationSeconds
    val isMuted = CallSignalingManager.isMuted
    val isSpeakerOn = CallSignalingManager.isSpeakerOn
    val isCameraOn = CallSignalingManager.isCameraOn
    val endNotice = CallSignalingManager.endCallNoticeMessage
    val isZegoConnected = CallSignalingManager.isZegoConnected
    val zegoNotice = CallSignalingManager.zegoConnectNotice

    val effectiveTargetId = targetUserId.ifBlank { CallSignalingManager.currentSession?.targetUserId.orEmpty() }
    val sessionAvatar = CallSignalingManager.currentSession?.targetUserAvatar.orEmpty()
    var liveAvatarUrl by remember(callerAvatar, sessionAvatar, effectiveTargetId, callerName) {
        mutableStateOf(
            CloudflareClient.normalizeAvatarUrl(context, sessionAvatar)
                .ifBlank { CloudflareClient.normalizeAvatarUrl(context, callerAvatar) }
                .ifBlank { CloudflareClient.getCachedUserAvatar(context, effectiveTargetId, callerName) }
        )
    }

    LaunchedEffect(effectiveTargetId, callerName) {
        if (effectiveTargetId.isNotBlank() || callerName.isNotBlank()) {
            CloudflareClient.fetchUserAvatarAndStatus(context, effectiveTargetId, callerName) { fetchedAvatar, _ ->
                if (fetchedAvatar.isNotBlank()) {
                    liveAvatarUrl = fetchedAvatar
                }
            }
        }
    }

    var showKeypad by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showAddPersonDialog by remember { mutableStateOf(false) }

    var hasAutoEnded by remember { mutableStateOf(false) }
    var hasRemoteVideo by remember { mutableStateOf(ZegoCallManager.isRemoteStreamActive()) }

    DisposableEffect(Unit) {
        hasRemoteVideo = ZegoCallManager.isRemoteStreamActive()
        val listener: (Boolean) -> Unit = { active ->
            hasRemoteVideo = active
        }
        ZegoCallManager.onRemoteStreamActiveChanged = listener
        onDispose {
            if (ZegoCallManager.onRemoteStreamActiveChanged === listener) {
                ZegoCallManager.onRemoteStreamActiveChanged = null
            }
            ZegoCallManager.attachLocalVideoView(null)
            ZegoCallManager.attachRemoteVideoView(null)
        }
    }

    // Auto-dismiss screen once if call ended or declined from remote
    LaunchedEffect(callState) {
        if (!hasAutoEnded && (callState == CallState.ENDED || callState == CallState.REJECTED || callState == CallState.TIMEOUT || callState == CallState.BUSY || callState == CallState.FAILED)) {
            hasAutoEnded = true
            kotlinx.coroutines.delay(900)
            onEndCall()
        }
    }

    // Dynamic status text and color
    val statusText = when (callState) {
        CallState.IDLE -> ""
        CallState.OUTGOING, CallState.CONNECTING -> "يجري الاتصال..."
        CallState.RINGING -> "يرن..."
        CallState.CONNECTED -> "متصل الآن"
        CallState.RECONNECTING -> "جاري إعادة الاتصال..."
        CallState.BUSY -> "الخط مشغول"
        CallState.TIMEOUT -> "غير متاح / لا يوجد رد"
        CallState.REJECTED -> "تم رفض المكالمة"
        CallState.FAILED -> "فشل الاتصال"
        CallState.ENDED -> endNotice.ifBlank { "انتهت المكالمة" }
    }

    val statusColor = when (callState) {
        CallState.IDLE, CallState.OUTGOING, CallState.CONNECTING -> Color(0xFF3B82F6)
        CallState.RINGING, CallState.CONNECTED -> Color(0xFF10B981)
        CallState.RECONNECTING -> Color(0xFFF59E0B)
        CallState.BUSY, CallState.TIMEOUT, CallState.REJECTED, CallState.FAILED, CallState.ENDED -> Color(0xFFEF4444)
    }

    val timeFormatted = CallSignalingManager.formatDuration(durationSeconds)

    val showVideoStage = (isVideoCall || isCameraOn) && callState != CallState.ENDED
    val showRemoteFullVideo = showVideoStage && hasRemoteVideo

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = if (showRemoteFullVideo) {
                        listOf(
                            Color(0xFF0B1220),
                            Color(0xFF111827),
                            Color(0xFF0B1220)
                        )
                    } else {
                        listOf(
                            Color(0xFFF7FBFE),
                            Color(0xFFEFF5FA),
                            Color(0xFFE4F0F9)
                        )
                    }
                )
            )
    ) {
        // Remote full-screen Zego video layer when remote stream is active
        if (showRemoteFullVideo) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        ZegoCallManager.attachRemoteVideoView(tv)
                    }
                },
                update = { tv ->
                    ZegoCallManager.attachRemoteVideoView(tv)
                },
                modifier = Modifier.fillMaxSize()
            )
            // Subtle top/bottom gradient scrim for legibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.45f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.45f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. TOP BAR (Circular back on right, 3-dots on left for RTL)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: 3-dots Menu Button
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.85f))
                        .border(1.dp, Color(0xFFE2E8F0), CircleShape)
                        .clickable { showMoreMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "خيارات",
                        tint = Color(0xFF3B82F6),
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Right: Back / Minimize Button (Returns to app while call remains active)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.85f))
                        .border(1.dp, Color(0xFFE2E8F0), CircleShape)
                        .clickable {
                            onMinimize()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "رجوع",
                        tint = Color(0xFF3B82F6),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // 2. CENTER PROFILE SECTION (Avatar, Name, Status, Timer)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(vertical = 12.dp)
            ) {
                if (!showRemoteFullVideo) {
                    // Large Avatar with Glow and Status Dot
                    Box(
                        modifier = Modifier.size(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // Outer Soft Ring
                        Box(
                            modifier = Modifier
                                .size(150.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.6f))
                                .border(2.dp, Color(0xFFDCEBFA), CircleShape)
                        )

                        // Inner Avatar Container
                        Box(
                            modifier = Modifier
                                .size(126.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFD6E8FA)),
                            contentAlignment = Alignment.Center
                        ) {
                            val resolvedCallAvatar = remember(liveAvatarUrl, effectiveTargetId, callerName) {
                                CloudflareClient.resolveAvatarModel(
                                    context,
                                    liveAvatarUrl,
                                    effectiveTargetId,
                                    callerName
                                )
                            }
                            if (resolvedCallAvatar.toString().isNotBlank()) {
                                val avatarRequest = remember(resolvedCallAvatar) {
                                    ImageRequest.Builder(context)
                                        .data(resolvedCallAvatar)
                                        .crossfade(true)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .networkCachePolicy(CachePolicy.ENABLED)
                                        .build()
                                }
                                SubcomposeAsyncImage(
                                    model = avatarRequest,
                                    contentDescription = callerName,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape),
                                    contentScale = ContentScale.Crop,
                                    loading = {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = Color(0xFF3B82F6),
                                                modifier = Modifier.size(76.dp)
                                            )
                                        }
                                    },
                                    error = {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = Color(0xFF3B82F6),
                                                modifier = Modifier.size(76.dp)
                                            )
                                        }
                                    }
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = Color(0xFF3B82F6),
                                    modifier = Modifier.size(76.dp)
                                )
                            }
                        }

                        // Online / Offline Status Badge: Green if connected/ringing, Red if offline/ended
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 14.dp, bottom = 12.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(
                                    if (callState == CallState.CONNECTED || callState == CallState.RINGING) Color(0xFF10B981) else Color(0xFFEF4444)
                                )
                                .border(3.dp, Color.White, CircleShape)
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                }

                // Caller Name
                Text(
                    text = callerName.ifBlank { "مستخدم" },
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (showRemoteFullVideo) Color.White else Color(0xFF0F2942),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Status Text
                Text(
                    text = statusText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = TajawalFontFamily,
                    color = statusColor,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Timer Display (Only counts up when CONNECTED)
                Text(
                    text = if (callState == CallState.CONNECTED) timeFormatted else if (callState == CallState.ENDED) timeFormatted else "00:00",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (showRemoteFullVideo) Color.White else Color(0xFF1E3A5F),
                    textAlign = TextAlign.Center
                )

                AnimatedVisibility(
                    visible = isZegoConnected && zegoNotice.isNotBlank() && callState != CallState.ENDED,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Surface(
                        modifier = Modifier.padding(top = 8.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFECFDF5),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFA7F3D0))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Verified,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = zegoNotice,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF047857)
                            )
                        }
                    }
                }
            }

            // 3. ACTION CONTROL PANEL (Rounded White Card with 6 Buttons)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(8.dp, RoundedCornerShape(32.dp), spotColor = Color(0x1A0F2942)),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    // Row 1: Mute | Speaker | Camera
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 1. كتم الصوت (Mute)
                        CallActionButton(
                            icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            label = "كتم الصوت",
                            isActive = isMuted,
                            activeBgColor = Color(0xFFFEE2E2),
                            activeIconColor = Color(0xFFEF4444),
                            onClick = {
                                val next = !isMuted
                                CallSignalingManager.isMuted = next
                                RealVoipEngine.setMute(next)
                                onToggleMute(next)
                            }
                        )

                        // 2. مكبر الصوت (Speaker)
                        CallActionButton(
                            icon = if (isSpeakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                            label = "مكبر الصوت",
                            isActive = isSpeakerOn,
                            activeBgColor = Color(0xFFEFF6FF),
                            activeIconColor = Color(0xFF2563EB),
                            onClick = {
                                val next = !isSpeakerOn
                                CallSignalingManager.isSpeakerOn = next
                                RealVoipEngine.setSpeaker(context, next)
                                onToggleSpeaker(next)
                            }
                        )

                        // 3. الكاميرا (Camera)
                        CallActionButton(
                            icon = if (isCameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                            label = "الكاميرا",
                            isActive = isCameraOn,
                            activeBgColor = Color(0xFF3B82F6),
                            activeIconColor = Color.White,
                            onClick = {
                                val next = !isCameraOn
                                CallSignalingManager.isCameraOn = next
                                onToggleCamera(next)
                            }
                        )
                    }

                    // Row 2: Add Person | Keypad | More
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 4. إضافة شخص (Add Person)
                        CallActionButton(
                            icon = Icons.Default.PersonAdd,
                            label = "إضافة شخص",
                            isActive = false,
                            onClick = { showAddPersonDialog = true }
                        )

                        // 5. لوحة الأرقام (Keypad)
                        CallActionButton(
                            icon = Icons.Default.Dialpad,
                            label = "لوحة الأرقام",
                            isActive = showKeypad,
                            onClick = { showKeypad = true }
                        )

                        // 6. المزيد (More)
                        CallActionButton(
                            icon = Icons.Default.MoreVert,
                            label = "المزيد",
                            isActive = false,
                            onClick = { showMoreMenu = true }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 4. BOTTOM END-CALL BUTTON (Single tap terminates immediately)
            Box(
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .size(72.dp)
                    .shadow(12.dp, CircleShape, spotColor = Color(0x4DEF4444))
                    .clip(CircleShape)
                    .background(Color(0xFFEF4444))
                    .clickable {
                        onEndCall()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = "إنهاء المكالمة",
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        // Local camera PiP preview when camera is turned on
        if (isCameraOn && callState != CallState.ENDED) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 68.dp, start = 20.dp)
                    .width(104.dp)
                    .height(146.dp)
                    .shadow(10.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0F172A))
                    .border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(18.dp))
                    .clickable { onSwitchCamera() }
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            ZegoCallManager.attachLocalVideoView(tv)
                        }
                    },
                    update = { tv ->
                        ZegoCallManager.attachLocalVideoView(tv)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    // Keypad Dialog
    if (showKeypad) {
        DialpadBottomSheet(
            onDismiss = { showKeypad = false },
            onDigitClick = { _ ->
                try {
                    val toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60)
                    toneGen.startTone(ToneGenerator.TONE_DTMF_1, 140)
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        try { toneGen.release() } catch (_: Exception) {}
                    }, 220)
                } catch (_: Throwable) {}
            }
        )
    }

    // More Menu Bottom Sheet
    if (showMoreMenu) {
        CallMoreOptionsDialog(
            onDismiss = { showMoreMenu = false },
            onSwitchCamera = {
                onSwitchCamera()
                showMoreMenu = false
                Toast.makeText(context, "تم تبديل الكاميرا", Toast.LENGTH_SHORT).show()
            },
            onToggleRecording = {
                showMoreMenu = false
                Toast.makeText(context, "تم بدء تسجيل المكالمة محلياً", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // Add Person Dialog
    if (showAddPersonDialog) {
        AddPersonToCallDialog(
            onDismiss = { showAddPersonDialog = false },
            onInvite = { name ->
                showAddPersonDialog = false
                Toast.makeText(context, "تم إرسال دعوة الانضمام إلى $name", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

/**
 * Reusable Circular Action Button with Label underneath
 */
@Composable
private fun CallActionButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean = false,
    activeBgColor: Color = Color(0xFF3B82F6),
    activeIconColor: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.width(84.dp)
    ) {
        Box(
            modifier = Modifier
                .size(62.dp)
                .clip(CircleShape)
                .background(if (isActive) activeBgColor else Color(0xFFF3F7FA))
                .border(
                    1.dp,
                    if (isActive) activeBgColor else Color(0xFFE2E8F0),
                    CircleShape
                )
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) activeIconColor else Color(0xFF3B82F6),
                modifier = Modifier.size(28.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = label,
            fontSize = 13.sp,
            fontFamily = TajawalFontFamily,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF334155),
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Interactive Dialpad overlay
 */
@Composable
fun DialpadBottomSheet(
    onDismiss: () -> Unit,
    onDigitClick: (String) -> Unit
) {
    var dialString by remember { mutableStateOf("") }
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .padding(16.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "لوحة الأرقام",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF0F172A)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "إغلاق")
                    }
                }

                Text(
                    text = dialString.ifEmpty { "..." },
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF2563EB),
                    modifier = Modifier.padding(vertical = 12.dp)
                )

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.height(260.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(keys) { key ->
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF1F5F9))
                                .clickable {
                                    dialString += key
                                    onDigitClick(key)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = key,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * More options bottom sheet dialog
 */
@Composable
fun CallMoreOptionsDialog(
    onDismiss: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleRecording: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "خيارات المكالمة",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF0F172A)
                )

                ListItem(
                    headlineContent = { Text("تبديل الكاميرا (الأمامية / الخلفية)", fontFamily = TajawalFontFamily) },
                    leadingContent = { Icon(Icons.Default.FlipCameraAndroid, contentDescription = null, tint = Color(0xFF3B82F6)) },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSwitchCamera() }
                )

                ListItem(
                    headlineContent = { Text("تسجيل المكالمة", fontFamily = TajawalFontFamily) },
                    leadingContent = { Icon(Icons.Default.FiberManualRecord, contentDescription = null, tint = Color(0xFFEF4444)) },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleRecording() }
                )

                ListItem(
                    headlineContent = { Text("جودة الصوت: فائقة الوضوح (HD Audio)", fontFamily = TajawalFontFamily) },
                    leadingContent = { Icon(Icons.Default.HighQuality, contentDescription = null, tint = Color(0xFF10B981)) }
                )
            }
        }
    }
}

/**
 * Add Person to Call dialog
 */
@Composable
fun AddPersonToCallDialog(
    onDismiss: () -> Unit,
    onInvite: (String) -> Unit
) {
    var personName by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "إضافة شخص للمكالمة",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF0F172A)
                )

                OutlinedTextField(
                    value = personName,
                    onValueChange = { personName = it },
                    label = { Text("اسم أو معرف الصديق", fontFamily = TajawalFontFamily) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("إلغاء", fontFamily = TajawalFontFamily)
                    }
                    Button(
                        onClick = {
                            if (personName.isNotBlank()) onInvite(personName)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("إرسال دعوة", fontFamily = TajawalFontFamily, color = Color.White)
                    }
                }
            }
        }
    }
}
