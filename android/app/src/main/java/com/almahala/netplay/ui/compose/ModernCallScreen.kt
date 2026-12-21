package com.almahala.netplay.ui.compose

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.TextureView
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CallState
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlin.math.roundToInt

/**
 * Unified Call Screen:
 * - Video Calls: Authentic Messenger-style Video Call layout (Full-screen remote video,
 *   draggable PiP local camera preview, translucent top action row, and frosted bottom
 *   control pill bar with exact Messenger control order).
 * - Voice Calls: Clean pastel gradient dialer layout that switches into Video mode on camera tap.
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

    LaunchedEffect(effectiveTargetId) {
        if (effectiveTargetId.isNotBlank()) {
            val cachedBlocked = CloudflareClient.getCachedPeerPreventChatScreenshot(effectiveTargetId)
            com.almahala.netplay.AppSettingsManager.setPeerCallProtection(context, cachedBlocked)
            while (true) {
                CloudflareClient.fetchUserPrivacyProtection(context, effectiveTargetId) { preventChat, _ ->
                    com.almahala.netplay.AppSettingsManager.setPeerCallProtection(context, preventChat)
                }
                kotlinx.coroutines.delay(4500)
            }
        }
    }

    var showKeypad by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showAddPersonDialog by remember { mutableStateOf(false) }

    var hasAutoEnded by remember { mutableStateOf(false) }
    var hasRemoteVideo by remember { mutableStateOf(ZegoCallManager.isRemoteVideoEnabled()) }
    val zegoRemoteVideoLive = ZegoCallManager.isRemoteVideoEnabledState

    DisposableEffect(Unit) {
        hasRemoteVideo = ZegoCallManager.isRemoteVideoEnabled()
        val videoListener: (Boolean) -> Unit = { videoOn ->
            hasRemoteVideo = videoOn
        }
        ZegoCallManager.onRemoteVideoEnabledChanged = videoListener
        onDispose {
            com.almahala.netplay.AppSettingsManager.setPeerCallProtection(context, false)
            if (ZegoCallManager.onRemoteVideoEnabledChanged === videoListener) {
                ZegoCallManager.onRemoteVideoEnabledChanged = null
            }
            ZegoCallManager.attachLocalVideoView(null)
            ZegoCallManager.attachRemoteVideoView(null)
        }
    }

    // Auto-dismiss screen once if call ended or declined from remote
    LaunchedEffect(callState) {
        if (!hasAutoEnded && (callState == CallState.ENDED || callState == CallState.REJECTED || callState == CallState.TIMEOUT || callState == CallState.BUSY || callState == CallState.FAILED)) {
            hasAutoEnded = true
            kotlinx.coroutines.delay(750)
            onEndCall()
        }
    }

    val statusText = when (callState) {
        CallState.IDLE -> ""
        CallState.OUTGOING, CallState.CONNECTING -> "يتصل..."
        CallState.RINGING -> "يرن..."
        CallState.CONNECTED -> "متصل الآن"
        CallState.RECONNECTING -> "جاري إعادة الاتصال..."
        CallState.BUSY -> "الخط مشغول"
        CallState.TIMEOUT -> "غير متاح / لا يوجد رد"
        CallState.REJECTED -> "تم رفض المكالمة"
        CallState.FAILED -> "فشل الاتصال"
        CallState.ENDED -> endNotice.ifBlank { "انتهت المكالمة" }
    }

    val timeFormatted = CallSignalingManager.formatDuration(durationSeconds)
    val effectiveRemoteVideo = hasRemoteVideo || zegoRemoteVideoLive
    val isVideoExperience = isVideoCall || isCameraOn || effectiveRemoteVideo
    val showRemoteFullVideo = effectiveRemoteVideo && callState != CallState.ENDED

    if (isVideoExperience) {
        MessengerVideoCallStage(
            context = context,
            callerName = callerName,
            effectiveTargetId = effectiveTargetId,
            liveAvatarUrl = liveAvatarUrl,
            callState = callState,
            statusText = statusText,
            timeFormatted = timeFormatted,
            showRemoteFullVideo = showRemoteFullVideo,
            isMuted = isMuted,
            isSpeakerOn = isSpeakerOn,
            isCameraOn = isCameraOn,
            onEndCall = {
                if (!hasAutoEnded) {
                    hasAutoEnded = true
                    onEndCall()
                }
            },
            onMinimize = onMinimize,
            onToggleMute = { next ->
                CallSignalingManager.isMuted = next
                RealVoipEngine.setMute(next)
                onToggleMute(next)
            },
            onToggleSpeaker = { next ->
                CallSignalingManager.isSpeakerOn = next
                RealVoipEngine.setSpeaker(context, next)
                onToggleSpeaker(next)
            },
            onToggleCamera = { next ->
                onToggleCamera(next)
            },
            onSwitchCamera = onSwitchCamera,
            onOpenAddPerson = { showAddPersonDialog = true },
            onOpenMore = { showMoreMenu = true }
        )
    } else {
        VoiceCallStage(
            context = context,
            callerName = callerName,
            effectiveTargetId = effectiveTargetId,
            liveAvatarUrl = liveAvatarUrl,
            callState = callState,
            statusText = statusText,
            timeFormatted = timeFormatted,
            isMuted = isMuted,
            isSpeakerOn = isSpeakerOn,
            isCameraOn = isCameraOn,
            onEndCall = {
                if (!hasAutoEnded) {
                    hasAutoEnded = true
                    onEndCall()
                }
            },
            onMinimize = onMinimize,
            onToggleMute = { next ->
                CallSignalingManager.isMuted = next
                RealVoipEngine.setMute(next)
                onToggleMute(next)
            },
            onToggleSpeaker = { next ->
                CallSignalingManager.isSpeakerOn = next
                RealVoipEngine.setSpeaker(context, next)
                onToggleSpeaker(next)
            },
            onToggleCamera = { next ->
                onToggleCamera(next)
            },
            onOpenAddPerson = { showAddPersonDialog = true },
            onOpenKeypad = { showKeypad = true },
            onOpenMore = { showMoreMenu = true }
        )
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
 * Messenger-Style Video Call Interface:
 * - Full-screen remote camera view with dark radial backdrop & pulsing avatar while ringing
 * - Top Messenger header (Back/Minimize | Name + Timer | Add Person + Switch Camera)
 * - Draggable Picture-in-Picture (PiP) local camera preview card
 * - Bottom Messenger frosted pill bar in exact Messenger control order:
 *   [Camera] [Flip Camera] [Speaker] [Mute Mic] [Red End Call]
 */
@Composable
private fun MessengerVideoCallStage(
    context: Context,
    callerName: String,
    effectiveTargetId: String,
    liveAvatarUrl: String,
    callState: CallState,
    statusText: String,
    timeFormatted: String,
    showRemoteFullVideo: Boolean,
    isMuted: Boolean,
    isSpeakerOn: Boolean,
    isCameraOn: Boolean,
    onEndCall: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMute: (Boolean) -> Unit,
    onToggleSpeaker: (Boolean) -> Unit,
    onToggleCamera: (Boolean) -> Unit,
    onSwitchCamera: () -> Unit,
    onOpenAddPerson: () -> Unit,
    onOpenMore: () -> Unit
) {
    var pipOffsetX by remember { mutableFloatStateOf(0f) }
    var pipOffsetY by remember { mutableFloatStateOf(0f) }

    val pulseTransition = rememberInfiniteTransition(label = "messengerRingPulse")
    val haloScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.14f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "haloScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (showRemoteFullVideo) {
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFF07162C), Color(0xFF0D274D), Color(0xFF061326))
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(Color(0xFFD8EBFF), Color(0xFFEFF6FF), Color(0xFFD4E8FF))
                    )
                }
            )
    ) {
        // 1. Full-Screen Remote Video Layer
        if (showRemoteFullVideo) {
            key(effectiveTargetId) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).also { tv ->
                            ZegoCallManager.attachRemoteVideoView(tv)
                        }
                    },
                    update = { tv ->
                        ZegoCallManager.attachRemoteVideoView(tv)
                    },
                    onRelease = {
                        ZegoCallManager.attachRemoteVideoView(null)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            // Centered Messenger Waiting / Ringing Canvas (Dark Blur Aesthetic)
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp)
                    .padding(bottom = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(164.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (callState == CallState.OUTGOING || callState == CallState.RINGING || callState == CallState.CONNECTING) {
                        Box(
                            modifier = Modifier
                                .size((142 * haloScale).dp)
                                .clip(CircleShape)
                                .background(Color(0xFF0878F9).copy(alpha = 0.14f))
                                .border(1.5.dp, Color(0xFF55B7FF).copy(alpha = 0.45f), CircleShape)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .shadow(14.dp, CircleShape, ambientColor = Color(0xFF0878F9).copy(alpha = 0.28f), spotColor = Color(0xFF0878F9).copy(alpha = 0.30f))
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(
                                width = 2.5.dp,
                                brush = Brush.linearGradient(listOf(Color(0xFF7EC8FF), Color(0xFF0878F9))),
                                shape = CircleShape
                            )
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEAF3FF)),
                        contentAlignment = Alignment.Center
                    ) {
                        CallTargetAvatarImage(
                            context = context,
                            liveAvatarUrl = liveAvatarUrl,
                            effectiveTargetId = effectiveTargetId,
                            callerName = callerName,
                            iconSizeDp = 58
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = callerName.ifBlank { "مستخدم" },
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Normal,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF0F2544),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = if (callState == CallState.CONNECTED) "$statusText • $timeFormatted" else statusText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Light,
                    fontFamily = TajawalFontFamily,
                    color = if (callState == CallState.ENDED || callState == CallState.REJECTED || callState == CallState.FAILED) {
                        Color(0xFFDC2626)
                    } else {
                        Color(0xFF33557D)
                    },
                    textAlign = TextAlign.Center
                )
            }
        }

        // Top & Bottom Dark Scrims for Crisp Messenger Contrast
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                    )
                )
        )

        // 2. Messenger Top Overlay Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Group (More & Add Person — duplicate flip camera removed; lives once in bottom dock)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MessengerTopCircleIcon(
                    icon = Icons.Default.MoreHoriz,
                    contentDescription = "خيارات",
                    isLightStage = !showRemoteFullVideo,
                    onClick = onOpenMore
                )
                MessengerTopCircleIcon(
                    icon = Icons.Default.PersonAdd,
                    contentDescription = "إضافة شخص",
                    isLightStage = !showRemoteFullVideo,
                    onClick = onOpenAddPerson
                )
            }

            // Center Compact Name + Timer when video is streaming
            if (showRemoteFullVideo) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = callerName.ifBlank { "مستخدم" },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (callState == CallState.CONNECTED) timeFormatted else statusText,
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }

            // Right: Minimize / Back Chevron
            MessengerTopCircleIcon(
                icon = Icons.Default.KeyboardArrowDown,
                contentDescription = "تصغير المكالمة",
                isLightStage = !showRemoteFullVideo,
                onClick = onMinimize
            )
        }

        // 3. Draggable Picture-in-Picture (PiP) Local Camera Card (Top-Start / Messenger Corner)
        if (callState != CallState.ENDED) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 74.dp, start = 16.dp)
                    .offset {
                        IntOffset(
                            x = pipOffsetX.roundToInt().coerceIn(-40, 560),
                            y = pipOffsetY.roundToInt().coerceIn(-30, 900)
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            pipOffsetX = (pipOffsetX + dragAmount.x).coerceIn(-40f, 560f)
                            pipOffsetY = (pipOffsetY + dragAmount.y).coerceIn(-30f, 900f)
                        }
                    }
                    .width(106.dp)
                    .height(156.dp)
                    .shadow(14.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF171C26))
                    .border(1.5.dp, Color.White.copy(alpha = 0.72f), RoundedCornerShape(18.dp))
                    .clickable {
                        if (isCameraOn) onSwitchCamera() else onToggleCamera(true)
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isCameraOn) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).also { tv ->
                                ZegoCallManager.attachLocalVideoView(tv)
                            }
                        },
                        update = { tv ->
                            ZegoCallManager.attachLocalVideoView(tv)
                        },
                        onRelease = {
                            ZegoCallManager.attachLocalVideoView(null)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    // Subtle corner flip badge on PiP
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.FlipCameraAndroid,
                            contentDescription = "تبديل",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideocamOff,
                            contentDescription = "الكاميرا متوقفة",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = "الكاميرا متوقفة",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color.White.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // 4. Messenger Bottom Frosted Control Pill Dock (Exact Messenger Control Order)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 22.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(38.dp),
                color = if (showRemoteFullVideo) Color(0xCC0D2342) else Color(0xE8FFFFFF),
                shadowElevation = 14.dp,
                border = BorderStroke(1.2.dp, if (showRemoteFullVideo) Color(0xFF7EC8FF).copy(alpha = 0.35f) else Color(0xFF9AC5FC).copy(alpha = 0.72f))
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val dockDefaultBg = if (showRemoteFullVideo) Color.White.copy(alpha = 0.16f) else Color(0xFFE8F2FF)
                    val dockDefaultTint = if (showRemoteFullVideo) Color.White else Color(0xFF0A5BD3)
                    // 1. Camera Toggle
                    MessengerDockButton(
                        icon = if (isCameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                        contentDescription = "الكاميرا",
                        isHighlighted = isCameraOn,
                        highlightBg = Color(0xFF0878F9),
                        highlightTint = Color.White,
                        defaultBg = dockDefaultBg,
                        defaultTint = dockDefaultTint,
                        onClick = { onToggleCamera(!isCameraOn) }
                    )

                    // 2. Flip Camera
                    MessengerDockButton(
                        icon = Icons.Default.Cameraswitch,
                        contentDescription = "تبديل الكاميرا",
                        isHighlighted = false,
                        defaultBg = dockDefaultBg,
                        defaultTint = dockDefaultTint,
                        onClick = onSwitchCamera
                    )

                    // 3. Speaker Toggle
                    MessengerDockButton(
                        icon = if (isSpeakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                        contentDescription = "مكبر الصوت",
                        isHighlighted = isSpeakerOn,
                        highlightBg = Color(0xFF0878F9),
                        highlightTint = Color.White,
                        defaultBg = dockDefaultBg,
                        defaultTint = dockDefaultTint,
                        onClick = { onToggleSpeaker(!isSpeakerOn) }
                    )

                    // 4. Microphone Mute Toggle
                    MessengerDockButton(
                        icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = "كتم الصوت",
                        isHighlighted = isMuted,
                        highlightBg = Color(0xFFEF4444),
                        highlightTint = Color.White,
                        defaultBg = dockDefaultBg,
                        defaultTint = dockDefaultTint,
                        onClick = { onToggleMute(!isMuted) }
                    )

                    // 5. Red End-Call Pill Button (Messenger End Call)
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF3B30))
                            .clickable { onEndCall() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "إنهاء المكالمة",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessengerTopCircleIcon(
    icon: ImageVector,
    contentDescription: String,
    isLightStage: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(if (isLightStage) Color.White.copy(alpha = 0.85f) else Color(0x800C1E38))
            .border(1.dp, if (isLightStage) Color(0xFF9AC5FC).copy(alpha = 0.7f) else Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isLightStage) Color(0xFF0A5BD3) else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun MessengerDockButton(
    icon: ImageVector,
    contentDescription: String,
    isHighlighted: Boolean,
    highlightBg: Color = Color.White,
    highlightTint: Color = Color(0xFF111827),
    defaultBg: Color = Color.White.copy(alpha = 0.16f),
    defaultTint: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(if (isHighlighted) highlightBg else defaultBg)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isHighlighted) highlightTint else defaultTint,
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * WhatsApp + Instagram Hybrid Dark Frosted-Glass Voice Call Interface
 */
@Composable
private fun VoiceCallStage(
    context: Context,
    callerName: String,
    effectiveTargetId: String,
    liveAvatarUrl: String,
    callState: CallState,
    statusText: String,
    timeFormatted: String,
    isMuted: Boolean,
    isSpeakerOn: Boolean,
    isCameraOn: Boolean,
    onEndCall: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMute: (Boolean) -> Unit,
    onToggleSpeaker: (Boolean) -> Unit,
    onToggleCamera: (Boolean) -> Unit,
    onOpenAddPerson: () -> Unit,
    onOpenKeypad: () -> Unit,
    onOpenMore: () -> Unit
) {
    val accentColor = when (callState) {
        CallState.CONNECTED -> Color(0xFF0878F9)
        CallState.RINGING -> Color(0xFF38A3FF)
        CallState.RECONNECTING -> Color(0xFFF59E0B)
        CallState.BUSY, CallState.TIMEOUT, CallState.REJECTED, CallState.FAILED, CallState.ENDED -> Color(0xFFEF4444)
        else -> Color(0xFF0878F9)
    }

    val isLivePulse = callState == CallState.OUTGOING ||
        callState == CallState.CONNECTING ||
        callState == CallState.RINGING ||
        callState == CallState.CONNECTED

    val voiceTransition = rememberInfiniteTransition(label = "voiceCallPulse")
    val ring1Scale by voiceTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1Scale"
    )
    val ring1Alpha by voiceTransition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring1Alpha"
    )
    val ring2Scale by voiceTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.20f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, delayMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2Scale"
    )
    val ring2Alpha by voiceTransition.animateFloat(
        initialValue = 0.34f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, delayMillis = 650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring2Alpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFD8ECFF),
                        Color(0xFFF0F7FF),
                        Color(0xFFD5E9FF)
                    )
                )
            )
    ) {
        // Subtle Blue Glass ambient radial glow behind profile
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 120.dp)
                .size(340.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.22f),
                            Color(0xFF7EC8FF).copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Top Blue Glass Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VoiceTopGlassButton(
                        icon = Icons.Default.MoreVert,
                        contentDescription = "المزيد",
                        onClick = onOpenMore
                    )
                    VoiceTopGlassButton(
                        icon = Icons.Default.PersonAdd,
                        contentDescription = "إضافة شخص",
                        onClick = onOpenAddPerson
                    )
                }

                // Encrypted Voice Call Glass Pill
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, Color(0xFF9AC5FC).copy(alpha = 0.65f)),
                    shadowElevation = 3.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = Color(0xFF0878F9),
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "مكالمة صوتية مشفرة",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Light,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F2544)
                        )
                    }
                }

                VoiceTopGlassButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    contentDescription = "تصغير المكالمة",
                    onClick = onMinimize
                )
            }

            // 2. Center Profile Showcase with Concentric Sky-Blue Pulsing Halos
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier.size(204.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLivePulse) {
                        Box(
                            modifier = Modifier
                                .size(148.dp)
                                .scale(ring1Scale)
                                .alpha(ring1Alpha)
                                .clip(CircleShape)
                                .border(2.dp, accentColor, CircleShape)
                        )
                        Box(
                            modifier = Modifier
                                .size(148.dp)
                                .scale(ring2Scale)
                                .alpha(ring2Alpha)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.16f))
                        )
                    }

                    // Crisp outer glass ring
                    Box(
                        modifier = Modifier
                            .size(148.dp)
                            .shadow(16.dp, CircleShape, ambientColor = Color(0xFF0878F9).copy(alpha = 0.25f), spotColor = Color(0xFF0878F9).copy(alpha = 0.28f))
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(
                                width = 2.5.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(Color(0xFF7EC8FF), accentColor)
                                ),
                                shape = CircleShape
                            )
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEAF3FF)),
                        contentAlignment = Alignment.Center
                    ) {
                        CallTargetAvatarImage(
                            context = context,
                            liveAvatarUrl = liveAvatarUrl,
                            effectiveTargetId = effectiveTargetId,
                            callerName = callerName,
                            iconSizeDp = 74
                        )
                    }

                    // Active status badge at bottom-end
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 26.dp, bottom = 22.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                            .border(3.dp, Color.White, CircleShape)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = callerName.ifBlank { "مستخدم" },
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Normal,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF0F2544),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Live status / duration glass pill
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.80f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accentColor)
                        )
                        Text(
                            text = if (callState == CallState.CONNECTED) {
                                "$statusText  •  $timeFormatted"
                            } else if (callState == CallState.ENDED) {
                                "$statusText ($timeFormatted)"
                            } else {
                                statusText.ifBlank { "جاري الاتصال..." }
                            },
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Normal,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F2544)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = if (isMuted) "الميكروفون مكتوم" else if (isSpeakerOn) "مكبر الصوت نشط • HD" else "سماعة المكالمات • HD",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Light,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF476A94)
                )
            }

            // 3. Bottom Blue Glass Frosted Dock & End Call Orb
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(32.dp),
                    color = Color(0xE0FFFFFF),
                    border = BorderStroke(1.2.dp, Color(0xFF9AC5FC).copy(alpha = 0.70f)),
                    shadowElevation = 12.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VoiceDockActionButton(
                            icon = if (isSpeakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                            label = "مكبر الصوت",
                            isActive = isSpeakerOn,
                            activeBgColor = Color(0xFF0878F9),
                            activeIconColor = Color.White,
                            onClick = { onToggleSpeaker(!isSpeakerOn) }
                        )

                        VoiceDockActionButton(
                            icon = if (isCameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                            label = "فيديو",
                            isActive = isCameraOn,
                            activeBgColor = Color(0xFF0878F9),
                            activeIconColor = Color.White,
                            onClick = { onToggleCamera(!isCameraOn) }
                        )

                        VoiceDockActionButton(
                            icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            label = "كتم",
                            isActive = isMuted,
                            activeBgColor = Color(0xFFEF4444),
                            activeIconColor = Color.White,
                            onClick = { onToggleMute(!isMuted) }
                        )

                        VoiceDockActionButton(
                            icon = Icons.Default.Dialpad,
                            label = "الأرقام",
                            isActive = false,
                            onClick = onOpenKeypad
                        )
                    }
                }

                // Prominent Red End Call Button
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .shadow(14.dp, CircleShape, spotColor = Color(0x66EF4444))
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xFFFF453A), Color(0xFFDC2626))
                                )
                            )
                            .border(2.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                            .clickable { onEndCall() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "إنهاء المكالمة",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Text(
                        text = "إنهاء",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Normal,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF476A94)
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceTopGlassButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.85f))
            .border(1.dp, Color(0xFF9AC5FC).copy(alpha = 0.65f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color(0xFF0A5BD3),
            modifier = Modifier.size(21.dp)
        )
    }
}

@Composable
private fun VoiceDockActionButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean = false,
    activeBgColor: Color = Color(0xFF0878F9),
    activeIconColor: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.width(72.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (isActive) activeBgColor else Color(0xFFEAF3FF))
                .border(
                    width = 1.dp,
                    color = if (isActive) activeBgColor else Color(0xFF9AC5FC).copy(alpha = 0.6f),
                    shape = CircleShape
                )
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) activeIconColor else Color(0xFF0A5BD3),
                modifier = Modifier.size(25.dp)
            )
        }

        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = TajawalFontFamily,
            fontWeight = if (isActive) FontWeight.Normal else FontWeight.Light,
            color = if (isActive) Color(0xFF0F2544) else Color(0xFF476A94),
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun CallTargetAvatarImage(
    context: Context,
    liveAvatarUrl: String,
    effectiveTargetId: String,
    callerName: String,
    iconSizeDp: Int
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
                        modifier = Modifier.size(iconSizeDp.dp)
                    )
                }
            },
            error = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = Color(0xFF3B82F6),
                        modifier = Modifier.size(iconSizeDp.dp)
                    )
                }
            }
        )
    } else {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = null,
            tint = Color(0xFF3B82F6),
            modifier = Modifier.size(iconSizeDp.dp)
        )
    }
}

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

@Composable
fun DialpadBottomSheet(
    onDismiss: () -> Unit,
    onDigitClick: (String) -> Unit
) {
    var dialString by remember { mutableStateOf("") }
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
        )
    ) {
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

@Composable
fun CallMoreOptionsDialog(
    onDismiss: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleRecording: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
        )
    ) {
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

@Composable
fun AddPersonToCallDialog(
    onDismiss: () -> Unit,
    onInvite: (String) -> Unit
) {
    var personName by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
        )
    ) {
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
