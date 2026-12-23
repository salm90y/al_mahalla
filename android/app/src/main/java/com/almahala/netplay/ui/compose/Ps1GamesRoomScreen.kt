package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.core.CoreManager
import com.almahala.netplay.core.NativeCoreBridge
import com.almahala.netplay.core.PS1AudioPlayer
import com.almahala.netplay.input.GamepadManager
import com.almahala.netplay.input.PS1InputFrame
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import com.almahala.netplay.ui.GameSurfaceView
import com.almahala.netplay.ui.VirtualTouchOverlayView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.File
import java.util.UUID

private enum class Ps1RoomSubTab {
    PLATFORM,
    CHAT,
    CAMERAS,
    INTERCOM,
    USERS,
    GAMEPAD,
    SETTINGS
}

@Composable
fun Ps1GamesRoomScreen(
    roomId: String = "ps1_main_arcade",
    roomTitle: String = "غرفة ألعاب PS1",
    roomCode: String = "#PS1-ARCADE",
    isStealthMode: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val isDark = isAppInDarkTheme()
    val roomTokens = appTokens()

    AppSettingsManager.EnforceRoomScreenshotProtection()

    val localView = LocalView.current
    DisposableEffect(Unit) {
        var prevSound = true
        try {
            prevSound = localView.isSoundEffectsEnabled
            localView.isSoundEffectsEnabled = false
        } catch (_: Throwable) {}
        onDispose {
            try {
                localView.isSoundEffectsEnabled = prevSound
            } catch (_: Throwable) {}
        }
    }

    // Identity & Roles (identical to TvChannelsRoomScreen)
    val currentUserId = remember { CloudflareClient.getCurrentUserId(context) }
    val currentUserName = remember {
        if (isStealthMode) "مجهول" else CloudflareClient.getCurrentUsername(context).ifBlank { "لاعب المحلة" }
    }
    val currentUserEmail = remember { UserManager.getCurrentUser(context)?.email.orEmpty() }
    val userAliases = remember(currentUserId, currentUserName, currentUserEmail) {
        listOf(currentUserId, currentUserName, currentUserEmail).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
    val currentUserAvatar = remember(currentUserId, currentUserName) {
        UserManager.getCurrentUser(context)?.avatar?.takeIf { it.isNotBlank() }
            ?: CloudflareClient.getCachedUserAvatar(context, currentUserId, currentUserName)
    }
    val isAppOwner = remember { TvChannelsRoomManager.isAppOwner(context) }
    val isHost = remember(isAppOwner, isStealthMode) { !isStealthMode && isAppOwner }
    val zegoAudioRoomId = remember(roomId) { roomId.trim().ifBlank { "ps1_main_arcade" } }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }

    // UI Tabs & Dialogs
    var activeSubTab by remember(roomId) { mutableStateOf(Ps1RoomSubTab.PLATFORM) }
    var isPlayerExpanded by remember(roomId) { mutableStateOf(false) }
    var isFullscreenPlay by remember(roomId) { mutableStateOf(false) }
    var isRoomDisposed by remember(roomId) { mutableStateOf(false) }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var isDownloadCatalogOpen by remember { mutableStateOf(false) }
    var unreadChatCount by remember(roomId) { mutableIntStateOf(0) }

    // Embedded PS1 Games Library State
    val downloadedGames = remember { mutableStateListOf<Ps1GameItem>() }
    val catalogGames = remember { mutableStateListOf<Ps1GameItem>() }
    var isCatalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf("") }
    var selectedGame by remember { mutableStateOf<Ps1GameItem?>(null) }
    var gameToDelete by remember { mutableStateOf<Ps1GameItem?>(null) }

    val downloadProgressMap = remember { mutableStateMapOf<String, Int>() }
    val downloadBytesMap = remember { mutableStateMapOf<String, Pair<Long, Long>>() }
    val activeDownloadCalls = remember { mutableStateMapOf<String, Call>() }

    // Embedded Multi-Console Core & Virtual Controller State
    var emulatorConfig by remember { mutableStateOf(Ps1GamesManager.getCachedEmulatorConfig(context)) }
    val emulatorsList = remember { mutableStateListOf<EmulatorPlatform>().apply { addAll(Ps1GamesManager.getCachedEmulators(context)) } }
    val coreManager = remember { CoreManager(context.applicationContext) }
    val audioPlayer = remember { PS1AudioPlayer() }
    val gamepadManager = remember { GamepadManager() }

    var isEmulatorLoading by remember { mutableStateOf(false) }
    var isGameRunning by remember { mutableStateOf(false) }
    var runningGameId by remember { mutableStateOf<String?>(null) }
    var emulatorErrorText by remember { mutableStateOf("") }
    var isGameMuted by remember { mutableStateOf(false) }
    var gameVolume by remember { mutableFloatStateOf(emulatorConfig.defaultVolume.coerceIn(0f, 1f)) }

    // Virtual Gamepad Customization & Combined Touch Input State
    var showTouchControls by remember { mutableStateOf(true) }
    var dpadScale by remember { mutableFloatStateOf(1.0f) }
    var actionScale by remember { mutableFloatStateOf(1.0f) }
    var controlsAlpha by remember { mutableFloatStateOf(0.75f) }
    var hapticEnabled by remember { mutableStateOf(emulatorConfig.hapticsDefault) }
    var touchOverlayRef by remember { mutableStateOf<VirtualTouchOverlayView?>(null) }
    var overlayTouchMask by remember { mutableIntStateOf(0) }
    var panelTouchMask by remember { mutableIntStateOf(0) }

    LaunchedEffect(overlayTouchMask, panelTouchMask) {
        gamepadManager.updateTouchMask(overlayTouchMask or panelTouchMask)
    }

    // Push live gamepad settings into the native overlay view
    LaunchedEffect(touchOverlayRef, showTouchControls, dpadScale, actionScale, controlsAlpha, hapticEnabled, isGameRunning) {
        touchOverlayRef?.let { overlay ->
            overlay.isControlsVisible = isGameRunning && showTouchControls
            overlay.dpadScale = dpadScale
            overlay.actionScale = actionScale
            overlay.controlsAlpha = controlsAlpha
            overlay.hapticEnabled = hapticEnabled
            overlay.refreshLayout()
        }
    }

    LaunchedEffect(gameVolume, isGameMuted, isGameRunning) {
        if (isGameRunning) {
            audioPlayer.setVolume(if (isGameMuted) 0f else gameVolume)
            audioPlayer.setMuted(isGameMuted)
        }
    }

    // 60 FPS emulation loop while a game is actively running
    LaunchedEffect(isGameRunning) {
        if (!isGameRunning) return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val frameNanos = 16_666_667L
            var nextFrame = System.nanoTime()
            while (isActive && isGameRunning) {
                val mask = gamepadManager.getCurrentInputMask()
                NativeCoreBridge.safeRunFrame(mask, 0)
                nextFrame += frameNanos
                val sleepMs = (nextFrame - System.nanoTime()) / 1_000_000L
                if (sleepMs > 0L) {
                    delay(sleepMs)
                } else if (sleepMs < -100L) {
                    nextFrame = System.nanoTime()
                }
            }
        }
    }

    fun stopEmbeddedGame() {
        isGameRunning = false
        isFullscreenPlay = false
        runningGameId = null
        overlayTouchMask = 0
        panelTouchMask = 0
        gamepadManager.updateTouchMask(0)
        runCatching { audioPlayer.stop() }
        runCatching { coreManager.unload() }
    }

    fun startEmbeddedGame(game: Ps1GameItem) {
        if (!game.isDownloaded || game.localPath.isBlank() || !File(game.localPath).exists()) {
            Toast.makeText(context, "يرجى تحميل اللعبة أولاً من متجر الألعاب", Toast.LENGTH_SHORT).show()
            return
        }
        selectedGame = game
        emulatorErrorText = ""
        isEmulatorLoading = true
        val targetPlatformId = game.platform.trim().lowercase().ifBlank { "ps1" }
        val matchedEmu = emulatorsList.firstOrNull { it.id.equals(targetPlatformId, true) }
            ?: Ps1GamesManager.getBuiltinEmulators().firstOrNull { it.id.equals(targetPlatformId, true) }
        coroutineScope.launch {
            if (isGameRunning) {
                isGameRunning = false
                runCatching { audioPlayer.stop() }
                runCatching { coreManager.unload() }
            }
            val (loaded, errMsg) = withContext(Dispatchers.IO) {
                val cfg = Ps1GamesManager.getCachedEmulatorConfig(context)
                val coreUrl = matchedEmu?.coreUrl?.takeIf { it.isNotBlank() }
                    ?: if (targetPlatformId == "ps1") cfg.coreUrl else ""
                val coreFile = matchedEmu?.coreFileName?.takeIf { it.isNotBlank() }
                    ?: if (targetPlatformId == "ps1") "pcsx_rearmed_libretro_android.so" else "${targetPlatformId}_libretro_android.so"
                val ok = coreManager.loadGame(
                    romPath = game.localPath,
                    customCoreUrl = coreUrl,
                    emulatorId = targetPlatformId,
                    coreFileName = coreFile
                )
                ok to coreManager.getLastError()
            }
            isEmulatorLoading = false
            if (loaded) {
                runningGameId = game.id
                isGameRunning = true
                if (emulatorConfig.audioEnabled) {
                    audioPlayer.setVolume(if (isGameMuted) 0f else gameVolume)
                    audioPlayer.setMuted(isGameMuted)
                    audioPlayer.start()
                }
                Toast.makeText(context, "تم تشغيل «${game.title}»", Toast.LENGTH_SHORT).show()
            } else {
                emulatorErrorText = errMsg.ifBlank { "تعذر تشغيل اللعبة. تأكد من جاهزية المحرك واتصال الإنترنت." }
                Toast.makeText(context, emulatorErrorText, Toast.LENGTH_LONG).show()
            }
        }
    }

    // Voice / Camera / Chat states (exact parity with TvChannelsRoomScreen)
    var isIntercomTalking by remember { mutableStateOf(false) }
    var isIntercomLoudspeaker by remember { mutableStateOf(true) }
    var isNoiseSuppressionEnabled by remember { mutableStateOf(true) }
    var isEchoCancellationEnabled by remember { mutableStateOf(true) }
    var isAutoGainControlEnabled by remember { mutableStateOf(true) }
    var micSensitivity by remember { mutableFloatStateOf(0.85f) }
    var isPushToTalkMode by remember { mutableStateOf(false) }
    var hasJoinedZegoAudio by remember(roomId) { mutableStateOf(false) }
    var hasRequestedBtConnectThisSession by remember { mutableStateOf(false) }

    var isCameraActive by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(true) }
    var cameraBoxSize by remember { mutableStateOf(CameraBoxSize.SMALL) }
    var cameraBoxShape by remember { mutableStateOf(CameraBoxShape.ROUNDED) }
    var cameraLayoutMode by remember { mutableStateOf(YouTubeCameraLayoutMode.ALL_SMALL) }
    var isCameraSettingsOpen by remember { mutableStateOf(false) }
    var individuallyExpandedUserId by remember(roomId) { mutableStateOf<String?>(null) }
    val locallyMutedAudioIds = remember { mutableStateMapOf<String, Boolean>() }

    var isSendingAudioNote by remember { mutableStateOf(false) }
    var isRecordingAudioNote by remember { mutableStateOf(false) }
    var audioRecordSeconds by remember { mutableIntStateOf(0) }
    var roomMediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var roomAudioFile by remember { mutableStateOf<File?>(null) }
    var isSendingImage by remember { mutableStateOf(false) }

    var selectedUserId by remember { mutableStateOf<String?>(null) }
    var isInviteFriendsDialogOpen by remember { mutableStateOf(false) }
    var friendsForInvite by remember {
        mutableStateOf(CloudflareClient.getLocalFriends(context).filter { !it.isBlocked })
    }
    var isLoadingInviteFriends by remember { mutableStateOf(false) }
    val invitedFriendIds = remember(roomId) { mutableStateListOf<String>() }

    var grantedVideoControl by remember(roomId) { mutableStateOf(false) }
    var grantedModerator by remember(roomId) { mutableStateOf(false) }

    val roomUsers = remember(roomId) {
        mutableStateListOf<YouTubeRoomUser>().apply {
            if (!isStealthMode) {
                add(
                    YouTubeRoomUser(
                        id = currentUserId,
                        name = currentUserName,
                        role = if (isHost) "مضيف الغرفة 👑" else if (isAppOwner) "مالك التطبيق 🛡️" else "لاعب",
                        isHost = isHost,
                        isOnline = true,
                        isSpeaking = false,
                        hasCameraActive = false,
                        isFrontCamera = true,
                        avatarBg = Color(0xFF2563EB),
                        canChangeVideo = isHost || isAppOwner,
                        avatarUrl = currentUserAvatar
                    )
                )
            }
        }
    }

    val myMemberRecord = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }
    val hasPlaybackPermission = !isStealthMode && (isHost || isAppOwner || grantedVideoControl || grantedModerator || (myMemberRecord?.canChangeVideo == true))

    val chatMessages = remember(roomId) {
        mutableStateListOf(
            YouTubeChatMessage(
                id = "sys_ps1_welcome_$roomId",
                sender = "النظام",
                text = "مرحباً بك في $roomTitle! الدردشة والصوت والكاميرات متصلة مباشرة 🎮",
                time = "الآن",
                isMe = false,
                avatarColor = Color(0xFF2563EB)
            )
        )
    }
    val chatListState = rememberLazyListState()
    var chatInputText by remember { mutableStateOf("") }

    fun reloadDownloaded() {
        val list = Ps1GamesManager.getDownloadedGames(context)
        downloadedGames.clear()
        downloadedGames.addAll(list)
        if (selectedGame == null || list.none { it.id == selectedGame?.id }) {
            selectedGame = list.firstOrNull()
        } else {
            selectedGame = list.firstOrNull { it.id == selectedGame?.id } ?: list.firstOrNull()
        }
    }

    fun refreshCatalog(showErrorToast: Boolean = false) {
        isCatalogLoading = true
        catalogError = ""
        Ps1GamesManager.fetchCatalog(context) { ok, games, err ->
            isCatalogLoading = false
            if (games.isNotEmpty() || ok) {
                catalogGames.clear()
                catalogGames.addAll(games)
            }
            if (!ok && !err.isNullOrBlank()) {
                catalogError = err
                if (showErrorToast) Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun upsertRemoteUser(
        uId: String,
        uName: String,
        role: String = "لاعب",
        hasCam: Boolean? = null,
        isFront: Boolean? = null,
        isTalking: Boolean? = null,
        voiceLevel: Float? = null,
        avatarUrl: String = "",
        canChangeVideo: Boolean? = null
    ) {
        if (uId.isBlank() || uId.equals(currentUserId, ignoreCase = true) || uId == "server" || uId.startsWith("stealth_")) return
        val safeName = uName.ifBlank { "لاعب" }
        if (avatarUrl.isNotBlank()) CloudflareClient.cacheUserAvatar(context, uId, safeName, avatarUrl)
        val friendAvatar = friendsForInvite.find {
            it.id.equals(uId, true) || (safeName != "لاعب" && (it.name.equals(safeName, true) || it.username.equals(safeName, true)))
        }?.avatarUrl.orEmpty()
        val resolvedAvatar = avatarUrl.ifBlank { friendAvatar }.ifBlank { CloudflareClient.getCachedUserAvatar(context, uId, safeName) }
        val idx = roomUsers.indexOfFirst { it.id.equals(uId, true) }
        val palette = listOf(Color(0xFF0284C7), Color(0xFF7C3AED), Color(0xFF059669), Color(0xFFD97706), Color(0xFFDB2777))
        val avatarColor = palette[kotlin.math.abs(uId.lowercase().hashCode()) % palette.size]
        if (idx >= 0) {
            val prev = roomUsers[idx]
            roomUsers[idx] = prev.copy(
                name = if (safeName != "لاعب") safeName else prev.name,
                role = if (role != "لاعب") role else prev.role,
                isOnline = true,
                hasCameraActive = hasCam ?: prev.hasCameraActive,
                isFrontCamera = isFront ?: prev.isFrontCamera,
                isSpeaking = isTalking ?: prev.isSpeaking,
                canChangeVideo = canChangeVideo ?: (prev.canChangeVideo || role.contains("مضيف") || role.contains("مشرف")),
                voiceLevel = voiceLevel ?: prev.voiceLevel,
                avatarUrl = resolvedAvatar.ifBlank { prev.avatarUrl }
            )
        } else {
            roomUsers.add(
                YouTubeRoomUser(
                    id = uId,
                    name = safeName,
                    role = role,
                    isHost = role.contains("مضيف"),
                    isOnline = true,
                    isSpeaking = isTalking ?: false,
                    hasCameraActive = hasCam ?: false,
                    isFrontCamera = isFront ?: true,
                    avatarBg = avatarColor,
                    canChangeVideo = canChangeVideo ?: (role.contains("مضيف") || role.contains("مشرف")),
                    voiceLevel = voiceLevel ?: 0.8f,
                    avatarUrl = resolvedAvatar
                )
            )
        }
    }

    fun exitRoomCleanly() {
        if (isRoomDisposed) return
        isRoomDisposed = true
        stopEmbeddedGame()
        remoteProtectedRoomUsers.clear()
        AppSettingsManager.setRemoteRoomProtection(context, false)
        activeDownloadCalls.values.forEach { runCatching { it.cancel() } }
        activeDownloadCalls.clear()
        try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
        try { roomMediaRecorder?.release() } catch (_: Throwable) {}
        roomMediaRecorder = null
        if (RoomNavState.activeRoomId == roomId) RoomNavState.clear()
        onBack()
    }

    val syncSocket = remember(roomId) {
        MoviesSyncWebSocket(
            context = context,
            roomId = roomId,
            isStealthMode = isStealthMode,
            onMovieChangeReceived = { _, _, _ -> },
            onPlaybackStateReceived = { _, _ -> },
            onChatMessageReceived = { incoming ->
                val converted = YouTubeChatMessage(
                    id = if (chatMessages.any { it.id == incoming.id }) "${incoming.id}_${UUID.randomUUID().toString().take(6)}" else incoming.id,
                    sender = incoming.sender,
                    text = when {
                        incoming.text.startsWith("[IMAGE]:") -> "📷 صورة"
                        incoming.text.startsWith("[AUDIO]:") -> "🎤 رسالة صوتية"
                        else -> incoming.text
                    },
                    time = incoming.time,
                    isMe = false,
                    avatarColor = incoming.avatarColor,
                    imageUrl = if (incoming.text.startsWith("[IMAGE]:")) incoming.text.removePrefix("[IMAGE]:") else incoming.imageUrl,
                    audioUrl = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(0) else incoming.audioUrl,
                    audioDurationSec = if (incoming.text.startsWith("[AUDIO]:")) incoming.text.removePrefix("[AUDIO]:").split("|").getOrNull(1)?.toIntOrNull() ?: 0 else incoming.audioDurationSec
                )
                chatMessages.add(converted)
                if (activeSubTab != Ps1RoomSubTab.CHAT) unreadChatCount++
            },
            onStateRequested = { client ->
                if (!isStealthMode) {
                    val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "لاعب"
                    val curLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, voiceLevel = curLevel, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHost) {
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                    }
                }
            },
            onMemberActionReceived = { targetId, action ->
                val matchesMe = targetId.equals(currentUserId, ignoreCase = true) ||
                    userAliases.any { it.equals(targetId.trim(), ignoreCase = true) }
                if (matchesMe) {
                    val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
                    when (action) {
                        "KICK" -> {
                            Toast.makeText(context, "تم إخراجك من الغرفة بواسطة المشرف", Toast.LENGTH_LONG).show()
                            exitRoomCleanly()
                        }
                        "MUTE_VOICE" -> {
                            isIntercomTalking = false
                            ZegoCallManager.stopPublishingAudio()
                            ZegoCallManager.setMicrophoneMute(true)
                            RealVoipEngine.setMute(true)
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                        }
                        "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                        "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                        "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                        "ALLOW_VIDEO" -> {
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                        }
                        "RESTRICT_VIDEO" -> {
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                        }
                        "SET_MODERATOR" -> {
                            grantedModerator = true
                            grantedVideoControl = true
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                        }
                        "DEMOTE" -> {
                            grantedModerator = false
                            grantedVideoControl = false
                            if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(role = "لاعب", canChangeVideo = false)
                        }
                    }
                } else {
                    val idx = roomUsers.indexOfFirst { it.id.equals(targetId, ignoreCase = true) }
                    if (idx >= 0) {
                        when (action) {
                            "KICK" -> roomUsers.removeAll { it.id.equals(targetId, ignoreCase = true) }
                            "MUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = true, isSpeaking = false)
                            "UNMUTE_VOICE" -> roomUsers[idx] = roomUsers[idx].copy(isMutedVoice = false)
                            "MUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = true)
                            "UNMUTE_CHAT" -> roomUsers[idx] = roomUsers[idx].copy(isMutedChat = false)
                            "ALLOW_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = true)
                            "RESTRICT_VIDEO" -> roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = false)
                            "SET_MODERATOR" -> roomUsers[idx] = roomUsers[idx].copy(role = "مشرف 🛡️", canChangeVideo = true)
                            "DEMOTE" -> roomUsers[idx] = roomUsers[idx].copy(role = "لاعب", canChangeVideo = false)
                        }
                    }
                }
            },
            onVoiceStateReceived = { uId, uName, talking -> upsertRemoteUser(uId, uName, isTalking = talking) },
            onVoiceLevelReceived = { uId, talking, level -> upsertRemoteUser(uId, "لاعب", isTalking = talking, voiceLevel = level) },
            onCameraStateReceived = { uId, uName, camOn, front -> upsertRemoteUser(uId, uName, hasCam = camOn, isFront = front) },
            onPresenceReceived = { uId, uName, status ->
                if (status == "offline") roomUsers.removeAll { it.id.equals(uId, true) }
                else upsertRemoteUser(uId, uName)
            },
            onMemberHelloReceived = { uId, uName, role, camOn, front, talking -> upsertRemoteUser(uId, uName, role = role, hasCam = camOn, isFront = front, isTalking = talking) },
            onMemberPermissionHelloReceived = { uId, canChange ->
                val idx = roomUsers.indexOfFirst { it.id.equals(uId, ignoreCase = true) }
                if (idx >= 0) roomUsers[idx] = roomUsers[idx].copy(canChangeVideo = canChange || roomUsers[idx].canChangeVideo)
            },
            onMemberAvatarHelloReceived = { uId, avatarUrl -> upsertRemoteUser(uId, "لاعب", avatarUrl = avatarUrl) },
            onRoomPrivacyReceived = { uId, preventShot ->
                if (preventShot) remoteProtectedRoomUsers[uId] = true else remoteProtectedRoomUsers.remove(uId)
                AppSettingsManager.setRemoteRoomProtection(context, remoteProtectedRoomUsers.isNotEmpty())
            },
            onCameraLayoutReceived = { modeStr, _, shapeStr ->
                try { cameraLayoutMode = YouTubeCameraLayoutMode.valueOf(modeStr) } catch (_: Throwable) {}
                try { cameraBoxShape = CameraBoxShape.valueOf(shapeStr) } catch (_: Throwable) {}
            },
            onVideoAudioShareStateReceived = { _, _ -> },
            onRoomClosed = {
                Toast.makeText(context, "تم إغلاق الغرفة من قبل المشرف", Toast.LENGTH_LONG).show()
                exitRoomCleanly()
            }
        )
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            isCameraActive = true
            hasJoinedZegoAudio = true
            ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
            syncSocket.broadcastCameraState(true, isFrontCamera)
        }
    }
    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        if (perms[Manifest.permission.RECORD_AUDIO] == true) {
            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        }
    }
    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || isStealthMode) return@rememberLauncherForActivityResult
        isSendingImage = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) { isSendingImage = false }
                    return@launch
                }
                CloudflareClient.uploadMediaFile(context, bytes, "ps1_img_${System.currentTimeMillis()}.jpg", "image/jpeg") { ok, r2Url ->
                    coroutineScope.launch(Dispatchers.Main) {
                        isSendingImage = false
                        if (ok && !r2Url.isNullOrBlank()) {
                            chatMessages.add(YouTubeChatMessage("p_${System.currentTimeMillis()}", currentUserName, "📷 صورة", "الآن", true, imageUrl = r2Url))
                            syncSocket.broadcastChatMessage("[IMAGE]:$r2Url")
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { isSendingImage = false }
            }
        }
    }

    fun stopAudioNote(send: Boolean) {
        if (!isRecordingAudioNote) return
        val dur = audioRecordSeconds.coerceAtLeast(1)
        isRecordingAudioNote = false
        try { roomMediaRecorder?.stop() } catch (_: Exception) {}
        try { roomMediaRecorder?.release() } catch (_: Exception) {}
        roomMediaRecorder = null
        val outFile = roomAudioFile
        roomAudioFile = null
        if (send && outFile != null && outFile.exists() && outFile.length() > 800L) {
            isSendingAudioNote = true
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bytes = outFile.readBytes()
                    CloudflareClient.uploadMediaFile(context, bytes, "ps1_voice_${System.currentTimeMillis()}.m4a", "audio/mp4") { ok, r2Url ->
                        coroutineScope.launch(Dispatchers.Main) {
                            isSendingAudioNote = false
                            if (ok && !r2Url.isNullOrBlank()) {
                                chatMessages.add(YouTubeChatMessage("pv_${System.currentTimeMillis()}", currentUserName, "🎤 رسالة صوتية", "الآن", true, audioUrl = r2Url, audioDurationSec = dur))
                                syncSocket.broadcastChatMessage("[AUDIO]:$r2Url|$dur")
                            }
                        }
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) { isSendingAudioNote = false }
                } finally { try { outFile.delete() } catch (_: Exception) {} }
            }
        } else {
            try { outFile?.delete() } catch (_: Exception) {}
        }
    }

    fun startAudioNote() {
        if (isRecordingAudioNote || isStealthMode) return
        if (isIntercomTalking) {
            isIntercomTalking = false
            try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
        try {
            val dir = File(context.cacheDir, "room_voice_notes").apply { mkdirs() }
            val outFile = File(dir, "ps1_voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96000)
                setAudioSamplingRate(44100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            roomMediaRecorder = rec
            roomAudioFile = outFile
            audioRecordSeconds = 0
            isRecordingAudioNote = true
        } catch (_: Exception) {
            isRecordingAudioNote = false
        }
    }

    val voiceNotePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startAudioNote()
    }

    LaunchedEffect(isRecordingAudioNote) {
        while (isRecordingAudioNote) {
            delay(1000)
            audioRecordSeconds++
            if (audioRecordSeconds >= 120) stopAudioNote(true)
        }
    }

    fun toggleCamera() {
        if (isStealthMode) return
        if (isCameraActive) {
            isCameraActive = false
            ZegoCallManager.stopWatchPartyCamera()
            syncSocket.broadcastCameraState(false, isFrontCamera)
        } else {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                isCameraActive = true
                hasJoinedZegoAudio = true
                ZegoCallManager.startWatchPartyCamera(context.applicationContext, zegoAudioRoomId, currentUserId, isFrontCamera)
                syncSocket.broadcastCameraState(true, isFrontCamera)
            } else cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun setTalking(talk: Boolean) {
        if (isStealthMode) { isIntercomTalking = false; return }
        if (talk && roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.isMutedVoice == true) {
            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
            return
        }
        if (talk) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED else true
            if (!hasMic) {
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBt && !hasRequestedBtConnectThisSession) {
                    needed.add(Manifest.permission.BLUETOOTH_CONNECT)
                    hasRequestedBtConnectThisSession = true
                }
                audioPermLauncher.launch(needed.toTypedArray())
                return
            }
            hasJoinedZegoAudio = true
            isIntercomTalking = true
            try {
                ZegoCallManager.setSpeakerEnabled(context.applicationContext, isIntercomLoudspeaker)
                ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
                ZegoCallManager.startPublishingAudio(context.applicationContext, zegoAudioRoomId, currentUserId)
            } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(true, ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
        } else {
            isIntercomTalking = false
            if (hasJoinedZegoAudio) try { ZegoCallManager.stopPublishingAudio() } catch (_: Throwable) {}
            syncSocket.broadcastVoiceState(false, 0.15f)
        }
    }

    var roomPermissionsReady by remember(roomId) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val entryPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        roomPermissionsReady = true
    }

    LaunchedEffect(activeSubTab) {
        if (activeSubTab == Ps1RoomSubTab.CHAT) unreadChatCount = 0
        if (activeSubTab == Ps1RoomSubTab.PLATFORM) refreshCatalog(showErrorToast = false)
    }
    LaunchedEffect(isDownloadCatalogOpen) {
        if (isDownloadCatalogOpen) refreshCatalog(showErrorToast = false)
    }
    LaunchedEffect(chatMessages.size, activeSubTab) {
        if (activeSubTab == Ps1RoomSubTab.CHAT && chatMessages.isNotEmpty()) {
            try { chatListState.animateScrollToItem(chatMessages.size - 1) } catch (_: Throwable) {}
        }
    }

    LaunchedEffect(isCameraActive, isFrontCamera, isIntercomTalking, micSensitivity) {
        val currentVoiceLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
        val idx = roomUsers.indexOfFirst { it.id.equals(currentUserId, ignoreCase = true) }
        if (idx >= 0) {
            roomUsers[idx] = roomUsers[idx].copy(
                hasCameraActive = isCameraActive,
                isFrontCamera = isFrontCamera,
                isSpeaking = isIntercomTalking,
                voiceLevel = currentVoiceLevel
            )
        }
    }

    LaunchedEffect(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled) {
        ZegoCallManager.setAudioProcessingOptions(isNoiseSuppressionEnabled, isEchoCancellationEnabled, isAutoGainControlEnabled)
    }

    // Initial load: games, catalog, silent Admin BIOS/config sync, permissions, room socket
    LaunchedEffect(roomId) {
        reloadDownloaded()
        val cached = Ps1GamesManager.getCachedCatalog(context)
        if (cached.isNotEmpty()) {
            catalogGames.clear()
            catalogGames.addAll(cached)
        }
        refreshCatalog(showErrorToast = false)

        // Silent BIOS & emulator config sync from standalone Admin app
        Ps1GamesManager.fetchAndSyncEmulatorConfig(context) { cfg, _ ->
            emulatorConfig = cfg
            gameVolume = cfg.defaultVolume.coerceIn(0f, 1f)
            hapticEnabled = cfg.hapticsDefault
        }
        Ps1GamesManager.fetchEmulators(context) { list ->
            if (list.isNotEmpty()) {
                emulatorsList.clear()
                emulatorsList.addAll(list)
            }
        }

        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!hasMic || !hasCam) entryPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA))
        else roomPermissionsReady = true

        delay(150)
        syncSocket.connect()
        if (!isStealthMode && !isRoomDisposed) {
            delay(350)
            val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHost) "مضيف الغرفة 👑" else "لاعب"
            syncSocket.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
            syncSocket.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
        }
    }

    LaunchedEffect(zegoAudioRoomId, roomPermissionsReady) {
        if (!roomPermissionsReady || isRoomDisposed) return@LaunchedEffect
        hasJoinedZegoAudio = true
        try {
            ZegoCallManager.joinWatchParty(
                context = context.applicationContext,
                roomId = zegoAudioRoomId,
                userId = currentUserId,
                userName = currentUserName,
                isStealthMode = isStealthMode,
                roomType = "ps1"
            )
        } catch (_: Throwable) {}
    }

    DisposableEffect(roomId, zegoAudioRoomId) {
        onDispose {
            stopEmbeddedGame()
            activeDownloadCalls.values.forEach { runCatching { it.cancel() } }
            activeDownloadCalls.clear()
            remoteProtectedRoomUsers.clear()
            AppSettingsManager.setRemoteRoomProtection(context, false)
            try { roomMediaRecorder?.stop() } catch (_: Throwable) {}
            try { roomMediaRecorder?.release() } catch (_: Throwable) {}
            roomMediaRecorder = null
            try { syncSocket.disconnect() } catch (_: Throwable) {}
            try {
                ZegoCallManager.stopWatchPartyCamera()
                ZegoCallManager.stopPublishingAudio()
                ZegoCallManager.endCall(context.applicationContext, zegoAudioRoomId)
                RealVoipEngine.stopVoipSession(context.applicationContext, zegoAudioRoomId)
            } catch (_: Throwable) {}
        }
    }

    fun startDownloadingGame(game: Ps1GameItem) {
        if (activeDownloadCalls.containsKey(game.id)) return
        downloadProgressMap[game.id] = 0
        downloadBytesMap[game.id] = 0L to game.fileSize
        val call = Ps1GamesManager.downloadGame(
            context = context,
            game = game,
            onProgress = { pct, done, total ->
                downloadProgressMap[game.id] = pct
                downloadBytesMap[game.id] = done to total
            },
            onFinished = { ok, updated, err ->
                activeDownloadCalls.remove(game.id)
                downloadProgressMap.remove(game.id)
                downloadBytesMap.remove(game.id)
                if (ok && updated != null) {
                    Toast.makeText(context, "تم تحميل «${updated.title}» بنجاح", Toast.LENGTH_SHORT).show()
                    reloadDownloaded()
                    selectedGame = updated
                    val idx = catalogGames.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) catalogGames[idx] = updated
                } else if (!err.isNullOrBlank()) {
                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                }
            }
        )
        if (call != null) {
            activeDownloadCalls[game.id] = call
        } else {
            downloadProgressMap.remove(game.id)
            downloadBytesMap.remove(game.id)
        }
    }

    BackHandler {
        when {
            isFullscreenPlay -> isFullscreenPlay = false
            isDownloadCatalogOpen -> isDownloadCatalogOpen = false
            selectedUserId != null -> selectedUserId = null
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            activeSubTab != Ps1RoomSubTab.PLATFORM -> activeSubTab = Ps1RoomSubTab.PLATFORM
            else -> isExitConfirmDialogOpen = true
        }
    }

    val roomScreenBg = if (roomTokens.isBlueGlass) Color.Transparent
    else if (isDark) DarkBg
    else if (AppSettingsManager.bgThemeState.value == "default") Color(0xFFF4F8FD)
    else getAppScreenBackground()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val density = LocalDensity.current
        val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0
        val isCompactChatTyping = isKeyboardOpen && activeSubTab == Ps1RoomSubTab.CHAT
        val playerHeight by animateDpAsState(
            targetValue = if (isPlayerExpanded && !isKeyboardOpen) 286.dp else 212.dp,
            animationSpec = tween(220),
            label = "ps1_player_height"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(roomScreenBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. EXACT SAME HEADER AS YOUTUBE / TV / MOVIES ROOMS
                SharedMediaRoomHeader(
                    roomTitle = roomTitle,
                    isDark = isDark,
                    onExitClick = { isExitConfirmDialogOpen = true }
                )
                Spacer(modifier = Modifier.height(4.dp))

                // 2. EXACT SAME ROUNDED 24.dp TOP STAGE — EMBEDDED PS1 EMULATOR OR PREVIEW
                Ps1EmbeddedStageBox(
                    selectedGame = selectedGame,
                    isGameRunning = isGameRunning,
                    isEmulatorLoading = isEmulatorLoading,
                    isFullscreenPlay = isFullscreenPlay,
                    emulatorErrorText = emulatorErrorText,
                    height = playerHeight,
                    isDark = isDark,
                    showTouchControls = showTouchControls,
                    dpadScale = dpadScale,
                    actionScale = actionScale,
                    controlsAlpha = controlsAlpha,
                    hapticEnabled = hapticEnabled,
                    onOverlayCreated = { touchOverlayRef = it },
                    onTouchMaskChanged = { overlayTouchMask = it },
                    onPlayClick = {
                        val game = selectedGame
                        if (game != null && game.isDownloaded) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            startEmbeddedGame(game)
                        } else {
                            refreshCatalog(showErrorToast = false)
                            isDownloadCatalogOpen = true
                        }
                    },
                    onStopClick = { stopEmbeddedGame() },
                    onToggleFullscreen = { isFullscreenPlay = !isFullscreenPlay },
                    onToggleTouchControls = { showTouchControls = !showTouchControls },
                    onOpenStoreClick = {
                        refreshCatalog(showErrorToast = false)
                        isDownloadCatalogOpen = true
                    }
                )

                val anySpeaking = roomUsers.any { it.isSpeaking } || isIntercomTalking
                val activeCamCount = roomUsers.count { it.hasCameraActive }

                // 3. EXACT SAME ROUNDED 22.dp DOCK BAR — ALL ROOM BUTTONS + GAMEPAD
                AnimatedVisibility(visible = !isCompactChatTyping) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(7.dp))
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = if (isDark) DarkSurface else Color.White,
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 4.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(1.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.SportsEsports,
                                        label = "الألعاب",
                                        isActive = activeSubTab == Ps1RoomSubTab.PLATFORM,
                                        badgeCount = if (downloadedGames.isNotEmpty()) downloadedGames.size else null,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.PLATFORM }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.ChatBubbleOutline,
                                        label = "الدردشة",
                                        isActive = activeSubTab == Ps1RoomSubTab.CHAT,
                                        badgeCount = unreadChatCount,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.CHAT }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.Videocam,
                                        label = "الكاميرا",
                                        isActive = activeSubTab == Ps1RoomSubTab.CAMERAS,
                                        badgeCount = activeCamCount,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.CAMERAS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.RecordVoiceOver,
                                        label = "الصوت",
                                        isActive = activeSubTab == Ps1RoomSubTab.INTERCOM,
                                        showLiveDot = anySpeaking,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.INTERCOM }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.PeopleOutline,
                                        label = "الأعضاء",
                                        isActive = activeSubTab == Ps1RoomSubTab.USERS,
                                        badgeCount = roomUsers.size,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.USERS }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.Gamepad,
                                        label = "التحكم",
                                        isActive = activeSubTab == Ps1RoomSubTab.GAMEPAD,
                                        showLiveDot = isGameRunning,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.GAMEPAD }
                                }
                                Box(Modifier.weight(1f), Alignment.Center) {
                                    YouTubeDockIconButton(
                                        icon = Icons.Default.Settings,
                                        label = "الضبط",
                                        isActive = activeSubTab == Ps1RoomSubTab.SETTINGS,
                                        isDark = isDark
                                    ) { activeSubTab = Ps1RoomSubTab.SETTINGS }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(7.dp))

                // 4. ACTIVE TAB CONTENT
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        Ps1RoomSubTab.PLATFORM -> {
                            Ps1PlatformTabContent(
                                games = downloadedGames,
                                selectedGame = selectedGame,
                                runningGameId = runningGameId,
                                catalogCount = catalogGames.size,
                                isDark = isDark,
                                onOpenGameStore = {
                                    refreshCatalog(showErrorToast = false)
                                    isDownloadCatalogOpen = true
                                },
                                onSelectGame = { selectedGame = it },
                                onPlayGame = { game ->
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    startEmbeddedGame(game)
                                },
                                onDeleteGame = { gameToDelete = it }
                            )
                        }

                        Ps1RoomSubTab.CHAT -> {
                            val isChatMuted = isStealthMode || (roomUsers.find { it.id == currentUserId }?.isMutedChat == true)
                            SharedMediaChatPanel(
                                messages = chatMessages,
                                chatListState = chatListState,
                                chatInputText = chatInputText,
                                onChatInputChange = { chatInputText = it },
                                isCompactChatTyping = isCompactChatTyping,
                                isStealthMode = isStealthMode,
                                isChatMuted = isChatMuted,
                                isRecordingAudioNote = isRecordingAudioNote,
                                audioRecordSeconds = audioRecordSeconds,
                                isSendingImage = isSendingImage,
                                isSendingAudioNote = isSendingAudioNote,
                                isIntercomTalking = isIntercomTalking,
                                isDark = isDark,
                                onSendText = { txt ->
                                    chatMessages.add(YouTubeChatMessage("pc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, txt, "الآن", true))
                                    syncSocket.broadcastChatMessage(txt)
                                    chatInputText = ""
                                },
                                onSendEmoji = { emoji ->
                                    chatMessages.add(YouTubeChatMessage("pc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}", currentUserName, emoji, "الآن", true))
                                    syncSocket.broadcastChatMessage(emoji)
                                },
                                onPickImage = { imagePickerLauncher.launch("image/*") },
                                onStartAudioNote = {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAudioNote()
                                    else voiceNotePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onStopAudioNote = { send -> stopAudioNote(send) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) }
                            )
                        }

                        Ps1RoomSubTab.CAMERAS -> {
                            val meUser = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }
                                ?: YouTubeRoomUser(currentUserId, currentUserName, if (isHost) "مضيف الغرفة 👑" else "لاعب", isHost = isHost, avatarUrl = currentUserAvatar)
                            val camEntries = remember(roomUsers.toList(), isStealthMode) {
                                val list = mutableListOf<YouTubeRoomUser>()
                                if (!isStealthMode) list.add(meUser)
                                list.addAll(roomUsers.filter { !it.id.equals(currentUserId, true) })
                                list.distinctBy { it.id.lowercase() }
                            }
                            SharedMediaCamerasPanel(
                                allCameraEntries = camEntries,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                isCameraActive = isCameraActive,
                                isFrontCamera = isFrontCamera,
                                isIntercomTalking = isIntercomTalking,
                                isMyVoiceModMuted = myMemberRecord?.isMutedVoice == true,
                                cameraBoxShape = cameraBoxShape,
                                cameraLayoutMode = cameraLayoutMode,
                                individuallyExpandedUserId = individuallyExpandedUserId,
                                locallyMutedAudioIds = locallyMutedAudioIds,
                                isCameraSettingsOpen = isCameraSettingsOpen,
                                onToggleCameraSettings = { isCameraSettingsOpen = !isCameraSettingsOpen },
                                onToggleLocalCamera = { toggleCamera() },
                                onFlipLocalCamera = {
                                    isFrontCamera = !isFrontCamera
                                    if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                                    syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
                                },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onSelectLayoutMode = { mode ->
                                    cameraLayoutMode = mode
                                    individuallyExpandedUserId = null
                                    syncSocket.broadcastCameraLayout(mode.name, cameraBoxSize.name, cameraBoxShape.name)
                                },
                                onSelectBoxShape = { shape ->
                                    cameraBoxShape = shape
                                    syncSocket.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, shape.name)
                                },
                                onSelectIndividualExpand = { individuallyExpandedUserId = it }
                            )
                        }

                        Ps1RoomSubTab.INTERCOM -> {
                            SharedMediaIntercomPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                zegoAudioRoomId = zegoAudioRoomId,
                                roomTypeTag = "ps1",
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isDark = isDark,
                                isMutedByMod = myMemberRecord?.isMutedVoice == true,
                                isIntercomTalking = isIntercomTalking,
                                isPushToTalkMode = isPushToTalkMode,
                                isIntercomLoudspeaker = isIntercomLoudspeaker,
                                isNoiseSuppressionEnabled = isNoiseSuppressionEnabled,
                                isEchoCancellationEnabled = isEchoCancellationEnabled,
                                isAutoGainControlEnabled = isAutoGainControlEnabled,
                                micSensitivity = micSensitivity,
                                shareVideoAudioEnabled = false,
                                onTogglePushToTalk = {
                                    isPushToTalkMode = !isPushToTalkMode
                                    if (isPushToTalkMode && isIntercomTalking) setTalking(false)
                                },
                                onToggleLoudspeaker = { isIntercomLoudspeaker = it },
                                onSetTalkingState = { setTalking(it) },
                                onToggleIntercom = { setTalking(!isIntercomTalking) },
                                onMicSensitivityChange = { micSensitivity = it },
                                onNoiseSuppressionChange = { isNoiseSuppressionEnabled = it },
                                onEchoCancellationChange = { isEchoCancellationEnabled = it },
                                onAutoGainChange = { isAutoGainControlEnabled = it },
                                onShareVideoAudioChange = {}
                            )
                        }

                        Ps1RoomSubTab.USERS -> {
                            SharedMediaUsersPanel(
                                roomUsers = roomUsers,
                                currentUserId = currentUserId,
                                isHost = isHost,
                                isAppOwner = isAppOwner,
                                isStealthMode = isStealthMode,
                                isDark = isDark,
                                selectedUserId = selectedUserId,
                                onSelectUserId = { selectedUserId = it },
                                onAction = { target, action ->
                                    val idx = roomUsers.indexOfFirst { it.id.equals(target.id, ignoreCase = true) }
                                    when (action) {
                                        "KICK" -> roomUsers.removeAll { it.id.equals(target.id, ignoreCase = true) }
                                        "SET_MODERATOR" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "مشرف 🛡️", canChangeVideo = true)
                                        "DEMOTE" -> if (idx >= 0) roomUsers[idx] = target.copy(role = "لاعب", canChangeVideo = false)
                                        "ALLOW_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = true)
                                        "RESTRICT_VIDEO" -> if (idx >= 0) roomUsers[idx] = target.copy(canChangeVideo = false)
                                        "MUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = true)
                                        "UNMUTE_VOICE" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedVoice = false)
                                        "MUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = true)
                                        "UNMUTE_CHAT" -> if (idx >= 0) roomUsers[idx] = target.copy(isMutedChat = false)
                                    }
                                    syncSocket.broadcastMemberAction(target.id, action)
                                },
                                onGreetUser = { u ->
                                    val msg = "مرحباً يا ${u.name}! 👋"
                                    chatMessages.add(YouTubeChatMessage("pg_${System.currentTimeMillis()}", currentUserName, msg, "الآن", true))
                                    syncSocket.broadcastChatMessage(msg)
                                    selectedUserId = null
                                },
                                onLeaveClick = { isExitConfirmDialogOpen = true },
                                onInviteFriendsClick = {
                                    isLoadingInviteFriends = true
                                    isInviteFriendsDialogOpen = true
                                    CloudflareClient.getFriendsList(context) { loaded ->
                                        friendsForInvite = loaded.filter { !it.isBlocked }
                                        isLoadingInviteFriends = false
                                    }
                                }
                            )
                        }

                        Ps1RoomSubTab.GAMEPAD -> {
                            val activePlatformName = selectedGame?.let { g ->
                                emulatorsList.firstOrNull { it.id.equals(g.platform, true) }?.shortName
                                    ?: g.platform.uppercase()
                            } ?: "PS1"
                            Ps1GamepadSettingsPanel(
                                isDark = isDark,
                                isGameRunning = isGameRunning,
                                selectedGameTitle = selectedGame?.title,
                                activePlatformLabel = activePlatformName,
                                showTouchControls = showTouchControls,
                                dpadScale = dpadScale,
                                actionScale = actionScale,
                                controlsAlpha = controlsAlpha,
                                hapticEnabled = hapticEnabled,
                                onVirtualPadMaskChange = { panelTouchMask = it },
                                onToggleTouchControls = { showTouchControls = it },
                                onDpadScaleChange = { dpadScale = it },
                                onActionScaleChange = { actionScale = it },
                                onControlsAlphaChange = { controlsAlpha = it },
                                onHapticChange = { hapticEnabled = it },
                                onResetDefaults = {
                                    dpadScale = 1.0f
                                    actionScale = 1.0f
                                    controlsAlpha = 0.75f
                                    hapticEnabled = true
                                    showTouchControls = true
                                },
                                onFullscreenToggle = {
                                    if (isGameRunning) {
                                        isFullscreenPlay = true
                                    } else {
                                        val game = selectedGame
                                        if (game != null && game.isDownloaded) {
                                            startEmbeddedGame(game)
                                            isFullscreenPlay = true
                                        } else {
                                            Toast.makeText(context, "اختر لعبة من «الألعاب» لتشغيلها أولاً", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            )
                        }

                        Ps1RoomSubTab.SETTINGS -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // 1. Room Identity Card (matching TvChannelsRoomScreen)
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                                Text(
                                                    text = roomTitle,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isHost) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.5f) else Color(0xFFEFF6FF)) else (if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9))
                                            ) {
                                                Text(
                                                    text = if (isHost) "مضيف الغرفة 👑" else "لاعب متصل 🎮",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isHost) Color(0xFF2563EB) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "معرّف الغرفة: $roomId • كود الانضمام: $roomCode",
                                            fontSize = 10.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                }

                                // 2. Display & Audio Controls (NO legacy emulator button, NO BIOS/ROM pickers!)
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isDark) DarkSurface else Color.White,
                                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(19.dp))
                                            Text(
                                                text = "إعدادات العرض والصوت",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                            )
                                        }

                                        SettingsSwitchRow(
                                            title = "تكبير شاشة العرض",
                                            subtitle = "توسيع إطار شاشة اللعبة في الأعلى",
                                            checked = isPlayerExpanded,
                                            isDark = isDark
                                        ) { isPlayerExpanded = it }

                                        SettingsSwitchRow(
                                            title = "كتم صوت اللعبة",
                                            subtitle = "إيقاف صوت اللعبة مؤقتاً أثناء التحدث",
                                            checked = isGameMuted,
                                            isDark = isDark
                                        ) { isGameMuted = it }

                                        Column(modifier = Modifier.padding(top = 2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isGameMuted || gameVolume == 0f) Icons.Default.VolumeOff else if (gameVolume > 0.5f) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                                        contentDescription = null,
                                                        tint = Color(0xFF2563EB),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        text = "مستوى صوت اللعبة",
                                                        fontSize = 11.sp,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                    )
                                                }
                                                Text(
                                                    text = if (isGameMuted) "مكتوم" else "${(gameVolume * 100).toInt()}%",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF2563EB)
                                                )
                                            }
                                            Slider(
                                                value = gameVolume,
                                                onValueChange = {
                                                    gameVolume = it
                                                    if (isGameMuted && it > 0.01f) isGameMuted = false
                                                },
                                                valueRange = 0f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(0xFF2563EB),
                                                    activeTrackColor = Color(0xFF2563EB),
                                                    inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFE2EAFD)
                                                )
                                            )
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isDark) Color(0xFF052E16) else Color(0xFFF0FDF4),
                                            border = BorderStroke(1.dp, if (isDark) Color(0xFF14532D) else Color(0xFFBBF7D0)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(Icons.Default.Verified, contentDescription = null, tint = Color(0xFF16A34A), modifier = Modifier.size(16.dp))
                                                Text(
                                                    text = "ملف BIOS وإعدادات المحرك تدار وتحدث تلقائياً من السحابة ولا تحتاج أي ضبط يدوي.",
                                                    fontSize = 10.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D)
                                                )
                                            }
                                        }
                                    }
                                }

                                // 3. Microphone Sensitivity Bar (matching TvChannelsRoomScreen)
                                MicrophoneSensitivitySliderCard(
                                    micSensitivity = micSensitivity,
                                    onSensitivityChange = {
                                        micSensitivity = it
                                        if (isIntercomTalking) syncSocket.broadcastVoiceState(true, ((it - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f))
                                    },
                                    isDark = isDark
                                )

                                // 4. Exit Room Card
                                SharedMediaExitRoomSettingsCard(
                                    isHost = isHost,
                                    isStealthMode = isStealthMode,
                                    canDeleteRoom = false,
                                    isDark = isDark,
                                    onLeaveClick = { isExitConfirmDialogOpen = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Fullscreen Embedded Game Overlay (keeps core alive inside the same room!)
    if (isFullscreenPlay && isGameRunning) {
        Dialog(
            onDismissRequest = { isFullscreenPlay = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                securePolicy = AppSettingsManager.composeRoomSecurePolicy()
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            val surface = GameSurfaceView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            }
                            val overlay = VirtualTouchOverlayView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                                isControlsVisible = showTouchControls
                                this.dpadScale = dpadScale
                                this.actionScale = actionScale
                                this.controlsAlpha = controlsAlpha
                                this.hapticEnabled = hapticEnabled
                                onInputMaskChanged = { gamepadManager.updateTouchMask(it) }
                            }
                            addView(surface)
                            addView(overlay)
                            touchOverlayRef = overlay
                        }
                    },
                    update = { container ->
                        val overlay = container.getChildAt(1) as? VirtualTouchOverlayView
                        if (overlay != null) {
                            overlay.isControlsVisible = showTouchControls
                            overlay.dpadScale = dpadScale
                            overlay.actionScale = actionScale
                            overlay.controlsAlpha = controlsAlpha
                            overlay.hapticEnabled = hapticEnabled
                            overlay.refreshLayout()
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Subtle top action controls in fullscreen
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = { isFullscreenPlay = false },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
                        ) {
                            Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.FullscreenExit, contentDescription = "تصغير", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                        Surface(
                            onClick = { showTouchControls = !showTouchControls },
                            shape = CircleShape,
                            color = if (showTouchControls) Color(0xFF2563EB).copy(alpha = 0.8f) else Color.Black.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
                        ) {
                            Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Gamepad, contentDescription = "إظهار/إخفاء عصا التحكم", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                    }

                    Surface(
                        onClick = { stopEmbeddedGame() },
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFDC2626).copy(alpha = 0.88f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("إيقاف", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                        }
                    }
                }
            }
        }
    }

    // NEARLY FULL-SCREEN GAME STORE OVERLAY (opened from "متجر الألعاب" button inside "الألعاب")
    if (isDownloadCatalogOpen) {
        Ps1CatalogOverlayDialog(
            games = catalogGames.toList(),
            isLoading = isCatalogLoading,
            errorText = catalogError,
            downloadProgressMap = downloadProgressMap,
            downloadBytesMap = downloadBytesMap,
            activeIds = activeDownloadCalls.keys.toSet(),
            isDark = isDark,
            onRefresh = { refreshCatalog(showErrorToast = true) },
            onDownload = { startDownloadingGame(it) },
            onCancelDownload = { gameId ->
                activeDownloadCalls[gameId]?.cancel()
                activeDownloadCalls.remove(gameId)
                downloadProgressMap.remove(gameId)
                downloadBytesMap.remove(gameId)
            },
            onPlayDownloaded = { game ->
                val localMatch = downloadedGames.firstOrNull { it.id == game.id } ?: game
                isDownloadCatalogOpen = false
                activeSubTab = Ps1RoomSubTab.PLATFORM
                startEmbeddedGame(localMatch)
            },
            onDeleteDownloaded = { game -> gameToDelete = game },
            onDismiss = { isDownloadCatalogOpen = false }
        )
    }

    if (isExitConfirmDialogOpen) {
        SharedMediaExitConfirmDialog(
            onDismiss = { isExitConfirmDialogOpen = false },
            onConfirmExit = {
                isExitConfirmDialogOpen = false
                exitRoomCleanly()
            }
        )
    }

    if (isInviteFriendsDialogOpen) {
        SharedMediaInviteFriendsDialog(
            roomId = roomId,
            roomTitle = roomTitle,
            roomCode = roomCode,
            privacyMode = RoomPrivacyMode.PUBLIC,
            currentUserId = currentUserId,
            friendsForInvite = friendsForInvite,
            isLoadingInviteFriends = isLoadingInviteFriends,
            invitedFriendIds = invitedFriendIds,
            onDismiss = { isInviteFriendsDialogOpen = false }
        )
    }

    gameToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { gameToDelete = null },
            title = { Text("حذف اللعبة المحملة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
            text = { Text("هل تريد حذف «${target.title}» من جهازك لتوفير المساحة؟", fontFamily = TajawalFontFamily) },
            confirmButton = {
                TextButton(onClick = {
                    if (runningGameId == target.id) stopEmbeddedGame()
                    Ps1GamesManager.deleteDownloadedGame(context, target)
                    reloadDownloaded()
                    val idx = catalogGames.indexOfFirst { it.id == target.id }
                    if (idx >= 0) {
                        catalogGames[idx] = catalogGames[idx].copy(isDownloaded = false, localPath = "", localCoverPath = "")
                    }
                    gameToDelete = null
                    Toast.makeText(context, "تم حذف اللعبة من الجهاز", Toast.LENGTH_SHORT).show()
                }) {
                    Text("حذف", color = Color(0xFFDC2626), fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { gameToDelete = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }
}

@Composable
private fun Ps1EmbeddedStageBox(
    selectedGame: Ps1GameItem?,
    isGameRunning: Boolean,
    isEmulatorLoading: Boolean,
    isFullscreenPlay: Boolean,
    emulatorErrorText: String,
    height: androidx.compose.ui.unit.Dp,
    isDark: Boolean,
    showTouchControls: Boolean,
    dpadScale: Float,
    actionScale: Float,
    controlsAlpha: Float,
    hapticEnabled: Boolean,
    onOverlayCreated: (VirtualTouchOverlayView) -> Unit,
    onTouchMaskChanged: (Int) -> Unit,
    onPlayClick: () -> Unit,
    onStopClick: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleTouchControls: () -> Unit,
    onOpenStoreClick: () -> Unit
) {
    val coverModel: Any? = remember(selectedGame?.localCoverPath, selectedGame?.coverUrl) {
        when {
            !selectedGame?.localCoverPath.isNullOrBlank() && File(selectedGame!!.localCoverPath).exists() -> File(selectedGame.localCoverPath)
            !selectedGame?.coverUrl.isNullOrBlank() -> selectedGame!!.coverUrl
            else -> null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF050A18))
            .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp)),
        contentAlignment = Alignment.Center
    ) {
        when {
            isGameRunning && !isFullscreenPlay -> {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            val surface = GameSurfaceView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            }
                            val overlay = VirtualTouchOverlayView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                                isControlsVisible = showTouchControls
                                this.dpadScale = dpadScale
                                this.actionScale = actionScale
                                this.controlsAlpha = controlsAlpha
                                this.hapticEnabled = hapticEnabled
                                onInputMaskChanged = onTouchMaskChanged
                            }
                            addView(surface)
                            addView(overlay)
                            onOverlayCreated(overlay)
                        }
                    },
                    update = { container ->
                        val overlay = container.getChildAt(1) as? VirtualTouchOverlayView
                        if (overlay != null) {
                            overlay.isControlsVisible = showTouchControls
                            overlay.dpadScale = dpadScale
                            overlay.actionScale = actionScale
                            overlay.controlsAlpha = controlsAlpha
                            overlay.hapticEnabled = hapticEnabled
                            overlay.refreshLayout()
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Compact overlay action bar in top corner
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        onClick = onToggleTouchControls,
                        shape = CircleShape,
                        color = if (showTouchControls) Color(0xFF2563EB).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.62f)
                    ) {
                        Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Gamepad, contentDescription = "عصا التحكم", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                    Surface(
                        onClick = onToggleFullscreen,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.62f)
                    ) {
                        Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "ملء الشاشة", tint = Color.White, modifier = Modifier.size(17.dp))
                        }
                    }
                    Surface(
                        onClick = onStopClick,
                        shape = CircleShape,
                        color = Color(0xFFDC2626).copy(alpha = 0.88f)
                    ) {
                        Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Stop, contentDescription = "إيقاف", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            isGameRunning && isFullscreenPlay -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(36.dp))
                    Text(
                        text = "اللعبة تعمل حالياً بملء الشاشة",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White
                    )
                }
            }

            isEmulatorLoading -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = Color(0xFF60A5FA), strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                    Text(
                        text = "جاري تشغيل اللعبة داخل الغرفة...",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White
                    )
                }
            }

            selectedGame != null -> {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = selectedGame.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1D4ED8), Color(0xFF020617))))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.22f),
                                    Color.Black.copy(alpha = 0.48f),
                                    Color.Black.copy(alpha = 0.86f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (emulatorErrorText.isNotBlank()) {
                        Text(
                            text = emulatorErrorText,
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFFFCA5A5),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF2563EB)) {
                            Text(
                                text = selectedGame.category,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = Ps1GamesManager.formatFileSize(selectedGame.fileSize),
                            fontSize = 10.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFFBFDBFE)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedGame.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Button(
                            onClick = onPlayClick,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("تشغيل", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                        }
                    }
                }
            }

            else -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF1E3A8A).copy(alpha = 0.65f))
                            .border(1.dp, Color(0xFF60A5FA).copy(alpha = 0.5f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(28.dp))
                    }
                    Text(
                        text = "بانتظار اختيار لعبة PS1",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "افتح «متجر الألعاب» داخل تبويب الألعاب لتحميل الألعاب والبدء مباشرة",
                        fontSize = 11.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF94A3B8),
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onOpenStoreClick,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.Storefront, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("متجر الألعاب", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                    }
                }
            }
        }
    }
}

@Composable
private fun Ps1PlatformTabContent(
    games: List<Ps1GameItem>,
    selectedGame: Ps1GameItem?,
    runningGameId: String?,
    catalogCount: Int,
    isDark: Boolean,
    onOpenGameStore: () -> Unit,
    onSelectGame: (Ps1GameItem) -> Unit,
    onPlayGame: (Ps1GameItem) -> Unit,
    onDeleteGame: (Ps1GameItem) -> Unit
) {
    val tokens = appTokens()
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // SLEEK "متجر الألعاب" BUTTON AT THE TOP INSIDE "منصة الألعاب"
        Surface(
            onClick = onOpenGameStore,
            shape = RoundedCornerShape(18.dp),
            color = Color.Transparent,
            shadowElevation = 3.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                if (isDark) Color(0xFF1D4ED8) else tokens.primaryLight,
                                if (isDark) Color(0xFF1E3A8A) else tokens.primaryDark
                            )
                        ),
                        RoundedCornerShape(18.dp)
                    )
                    .border(0.9.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = "متجر الألعاب",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "متجر الألعاب",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White,
                                maxLines = 1
                            )
                            Text(
                                text = "تصفح وتحميل الألعاب المتوفرة",
                                fontSize = 9.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color.White.copy(alpha = 0.82f),
                                maxLines = 1
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (catalogCount > 0) {
                            Box(
                                modifier = Modifier
                                    .background(Color.White.copy(alpha = 0.24f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "$catalogCount لعبة",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // DOWNLOADED GAMES AS BEAUTIFUL SQUARE CARDS BELOW THE STORE BUTTON
        if (games.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (isDark) DarkSurface else Color.White,
                    border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(26.dp))
                        }
                        Text(
                            text = "لا توجد ألعاب محملة حالياً",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "اضغط على «متجر الألعاب» بالأعلى لتحميل ألعابك لتظهر هنا بشكل مربعات أنيقة.",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 14.dp)
            ) {
                items(games, key = { it.id }) { game ->
                    val isSelected = selectedGame?.id == game.id
                    val isRunning = runningGameId == game.id
                    val coverModel: Any? = remember(game.localCoverPath, game.coverUrl) {
                        when {
                            game.localCoverPath.isNotBlank() && File(game.localCoverPath).exists() -> File(game.localCoverPath)
                            game.coverUrl.isNotBlank() -> game.coverUrl
                            else -> null
                        }
                    }

                    Surface(
                        onClick = { onSelectGame(game) },
                        shape = RoundedCornerShape(18.dp),
                        color = if (isDark) DarkSurface else Color.White,
                        border = BorderStroke(
                            width = if (isRunning) 2.dp else if (isSelected) 1.6.dp else 1.dp,
                            color = when {
                                isRunning -> Color(0xFF22C55E)
                                isSelected -> Color(0xFF2563EB)
                                isDark -> DarkBorder
                                else -> Color(0xFFE2EAFD)
                            }
                        ),
                        shadowElevation = if (isSelected || isRunning) 4.dp else 1.5.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // TRUE SQUARE COVER (aspectRatio(1f))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                                    .background(Color(0xFF0F172A))
                                    .clickable { onPlayGame(game) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (coverModel != null) {
                                    AsyncImage(
                                        model = coverModel,
                                        contentDescription = game.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E3A8A)))),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SportsEsports,
                                            contentDescription = null,
                                            tint = Color(0xFF60A5FA),
                                            modifier = Modifier.size(44.dp)
                                        )
                                    }
                                }

                                // Delete button corner
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(7.dp)
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.6f))
                                        .clickable { onDeleteGame(game) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFFCA5A5), modifier = Modifier.size(16.dp))
                                }

                                // Play badge corner
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(7.dp)
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(if (isRunning) Color(0xFF16A34A) else Color(0xFF2563EB).copy(alpha = 0.92f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isRunning) Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                                        contentDescription = "تشغيل",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            // Game Name underneath square cover
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = game.title,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = when {
                                        isRunning -> Color(0xFF16A34A)
                                        isSelected -> if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
                                        isDark -> DarkTextPrimary
                                        else -> Color(0xFF0F172A)
                                    },
                                    textAlign = TextAlign.Center,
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

@Composable
private fun Ps1GamepadSettingsPanel(
    isDark: Boolean,
    isGameRunning: Boolean,
    selectedGameTitle: String?,
    activePlatformLabel: String = "PS1",
    showTouchControls: Boolean,
    dpadScale: Float,
    actionScale: Float,
    controlsAlpha: Float,
    hapticEnabled: Boolean,
    onVirtualPadMaskChange: (Int) -> Unit,
    onToggleTouchControls: (Boolean) -> Unit,
    onDpadScaleChange: (Float) -> Unit,
    onActionScaleChange: (Float) -> Unit,
    onControlsAlphaChange: (Float) -> Unit,
    onHapticChange: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
    onFullscreenToggle: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var showPadSettings by remember { mutableStateOf(false) }
    val pressedBits = remember { mutableStateMapOf<Int, Boolean>() }

    fun setBit(bit: Int, pressed: Boolean) {
        if (pressedBits[bit] == pressed) return
        pressedBits[bit] = pressed
        var mask = 0
        pressedBits.forEach { (b, isDown) -> if (isDown) mask = mask or b }
        onVirtualPadMaskChange(mask)
        if (pressed && hapticEnabled) {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pressedBits.clear()
            onVirtualPadMaskChange(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // COMPACT HEADER BAR WITH SMALL SETTINGS GEAR ICON
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isDark) DarkSurface else Color.White,
            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF2563EB).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Gamepad,
                            contentDescription = null,
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "يد التحكم الافتراضية • $activePlatformLabel",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isGameRunning) (selectedGameTitle ?: "متصلة بالمحاكي الآن") else "جاهزة — اضغط للتجربة أو شغّل لعبة",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (isGameRunning) Color(0xFF10B981) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onFullscreenToggle,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2563EB).copy(alpha = 0.12f))
                            .border(1.dp, Color(0xFF2563EB).copy(alpha = 0.35f), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (isGameRunning) Icons.Default.Fullscreen else Icons.Default.PlayArrow,
                            contentDescription = if (isGameRunning) "ملء الشاشة" else "تشغيل",
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Small Settings Gear Button for Gamepad Customization
                    IconButton(
                        onClick = { showPadSettings = !showPadSettings },
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(
                                if (showPadSettings) Color(0xFF2563EB)
                                else if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9)
                            )
                            .border(
                                1.dp,
                                if (showPadSettings) Color(0xFF60A5FA)
                                else if (isDark) DarkBorder else Color(0xFFCBD5E1),
                                CircleShape
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "إعدادات يد التحكم",
                            tint = if (showPadSettings) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // AUTHENTIC FULL DUALSHOCK PS1 VIRTUAL CONTROLLER (FORCED LTR SO D-PAD IS LEFT, SYMBOLS RIGHT)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color(0xFF111827),
                border = BorderStroke(1.2.dp, Color(0xFF334155)),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF1E293B), Color(0xFF0F172A))
                            )
                        )
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. TOP SHOULDER TRIGGERS ROW (L2, L1 on Left — R1, R2 on Right)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Ps1ShoulderKey("L2", pressedBits[PS1InputFrame.BTN_L2] == true, width = 56.dp) { setBit(PS1InputFrame.BTN_L2, it) }
                            Ps1ShoulderKey("L1", pressedBits[PS1InputFrame.BTN_L1] == true, width = 56.dp) { setBit(PS1InputFrame.BTN_L1, it) }
                        }

                        // Analog / Power LED indicator
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "DUALSHOCK",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF94A3B8),
                                letterSpacing = 1.sp
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isGameRunning) Color(0xFFEF4444) else Color(0xFF475569))
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Ps1ShoulderKey("R1", pressedBits[PS1InputFrame.BTN_R1] == true, width = 56.dp) { setBit(PS1InputFrame.BTN_R1, it) }
                            Ps1ShoulderKey("R2", pressedBits[PS1InputFrame.BTN_R2] == true, width = 56.dp) { setBit(PS1InputFrame.BTN_R2, it) }
                        }
                    }

                    // 2. MAIN FACE: D-PAD (LEFT) | SELECT & START (CENTER) | △ ○ × □ (RIGHT)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // LEFT: AUTHENTIC UNIFIED D-PAD CROSS
                        Box(
                            modifier = Modifier.size(126.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF0B1120).copy(alpha = 0.7f))
                                    .border(1.dp, Color(0xFF334155).copy(alpha = 0.7f), CircleShape)
                            )
                            // Cross backing arms
                            Box(
                                modifier = Modifier
                                    .size(width = 36.dp, height = 104.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1F2937))
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 104.dp, height = 36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1F2937))
                            )
                            // Directional pressable buttons
                            Ps1DpadKey(
                                symbol = "▲",
                                isPressed = pressedBits[PS1InputFrame.BTN_UP] == true,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_UP, it) }
                            )
                            Ps1DpadKey(
                                symbol = "▼",
                                isPressed = pressedBits[PS1InputFrame.BTN_DOWN] == true,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_DOWN, it) }
                            )
                            Ps1DpadKey(
                                symbol = "◀",
                                isPressed = pressedBits[PS1InputFrame.BTN_LEFT] == true,
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_LEFT, it) }
                            )
                            Ps1DpadKey(
                                symbol = "▶",
                                isPressed = pressedBits[PS1InputFrame.BTN_RIGHT] == true,
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_RIGHT, it) }
                            )
                            // Center pivot dimple
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF111827))
                                    .border(0.8.dp, Color(0xFF374151), CircleShape)
                            )
                        }

                        // CENTER: SELECT & START PILLS
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        ) {
                            Ps1MenuKey(
                                label = "SELECT",
                                isPressed = pressedBits[PS1InputFrame.BTN_SELECT] == true,
                                onPressedChange = { setBit(PS1InputFrame.BTN_SELECT, it) }
                            )
                            Ps1MenuKey(
                                label = "START",
                                isPressed = pressedBits[PS1InputFrame.BTN_START] == true,
                                isStart = true,
                                onPressedChange = { setBit(PS1InputFrame.BTN_START, it) }
                            )
                        }

                        // RIGHT: CLASSIC PS1 ACTION DIAMOND (△ Green, ○ Red, × Blue, □ Pink)
                        Box(
                            modifier = Modifier.size(126.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF0B1120).copy(alpha = 0.7f))
                                    .border(1.dp, Color(0xFF334155).copy(alpha = 0.7f), CircleShape)
                            )
                            Ps1FaceButton(
                                symbol = "△",
                                accentColor = Color(0xFF22C55E),
                                isPressed = pressedBits[PS1InputFrame.BTN_TRIANGLE] == true,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 5.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_TRIANGLE, it) }
                            )
                            Ps1FaceButton(
                                symbol = "×",
                                accentColor = Color(0xFF3B82F6),
                                isPressed = pressedBits[PS1InputFrame.BTN_CROSS] == true,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_CROSS, it) }
                            )
                            Ps1FaceButton(
                                symbol = "□",
                                accentColor = Color(0xFFEC4899),
                                isPressed = pressedBits[PS1InputFrame.BTN_SQUARE] == true,
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 5.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_SQUARE, it) }
                            )
                            Ps1FaceButton(
                                symbol = "○",
                                accentColor = Color(0xFFEF4444),
                                isPressed = pressedBits[PS1InputFrame.BTN_CIRCLE] == true,
                                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 5.dp),
                                onPressedChange = { setBit(PS1InputFrame.BTN_CIRCLE, it) }
                            )
                        }
                    }

                    // Bottom grip hint
                    Text(
                        text = "يدعم اللمس المتعدد • اضغط أيقونة الترس بالأعلى لتخصيص الحجم والشفافية",
                        fontSize = 9.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF64748B),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // COLLAPSIBLE CONTROLLER SETTINGS (OPENED VIA SMALL GEAR ICON)
        AnimatedVisibility(visible = showPadSettings) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isDark) DarkSurface else Color.White,
                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                            Text(
                                text = "إعدادات وتخصيص يد التحكم",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                            )
                        }
                        IconButton(onClick = { showPadSettings = false }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                        }
                    }

                    HorizontalDivider(color = if (isDark) DarkBorder else Color(0xFFE2EAFD))

                    SettingsSwitchRow(
                        title = "إظهار أزرار اللمس فوق الشاشة",
                        subtitle = "عرض أزرار التحكم فوق اللعبة في وضع ملء الشاشة",
                        checked = showTouchControls,
                        isDark = isDark,
                        onCheckedChange = onToggleTouchControls
                    )

                    SettingsSwitchRow(
                        title = "اهتزاز لمسي عند الضغط",
                        subtitle = "تفعيل استجابة الاهتزاز الخفيف أثناء اللعب",
                        checked = hapticEnabled,
                        isDark = isDark,
                        onCheckedChange = onHapticChange
                    )

                    GamepadSliderItem(
                        label = "حجم أسهم الاتجاه (D-Pad)",
                        value = dpadScale,
                        valueRange = 0.7f..1.4f,
                        valueLabel = "${(dpadScale * 100).toInt()}%",
                        isDark = isDark,
                        onValueChange = onDpadScaleChange
                    )

                    GamepadSliderItem(
                        label = "حجم أزرار الأوامر (△ / ○ / × / □)",
                        value = actionScale,
                        valueRange = 0.7f..1.4f,
                        valueLabel = "${(actionScale * 100).toInt()}%",
                        isDark = isDark,
                        onValueChange = onActionScaleChange
                    )

                    GamepadSliderItem(
                        label = "شفافية أزرار الشاشة",
                        value = controlsAlpha,
                        valueRange = 0.25f..1.0f,
                        valueLabel = "${(controlsAlpha * 100).toInt()}%",
                        isDark = isDark,
                        onValueChange = onControlsAlphaChange
                    )

                    OutlinedButton(
                        onClick = onResetDefaults,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp)
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("إعادة ضبط الحجم الافتراضي", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                    }
                }
            }
        }
    }
}

@Composable
private fun Ps1ShoulderKey(
    label: String,
    isPressed: Boolean,
    width: androidx.compose.ui.unit.Dp = 56.dp,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isPressed) Color(0xFF2563EB) else Color(0xFF1F2937))
            .border(
                width = 1.dp,
                color = if (isPressed) Color(0xFF93C5FD) else Color(0xFF475569),
                shape = RoundedCornerShape(10.dp)
            )
            .pointerInput(label) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else Color(0xFFE2E8F0)
        )
    }
}

@Composable
private fun Ps1DpadKey(
    symbol: String,
    isPressed: Boolean,
    modifier: Modifier = Modifier,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isPressed) Color(0xFF2563EB) else Color(0xFF374151))
            .border(
                width = 0.8.dp,
                color = if (isPressed) Color(0xFF93C5FD) else Color(0xFF4B5563),
                shape = RoundedCornerShape(8.dp)
            )
            .pointerInput(symbol) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (isPressed) Color.White else Color(0xFFE5E7EB)
        )
    }
}

@Composable
private fun Ps1MenuKey(
    label: String,
    isPressed: Boolean,
    isStart: Boolean = false,
    onPressedChange: (Boolean) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .width(54.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(if (isStart) 6.dp else 11.dp))
                .background(if (isPressed) Color(0xFF2563EB) else Color(0xFF334155))
                .border(
                    width = 1.dp,
                    color = if (isPressed) Color(0xFF93C5FD) else Color(0xFF64748B),
                    shape = RoundedCornerShape(if (isStart) 6.dp else 11.dp)
                )
                .pointerInput(label) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitFirstDown(requireUnconsumed = false)
                            onPressedChange(true)
                            try {
                                waitForUpOrCancellation()
                            } finally {
                                onPressedChange(false)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isPressed) Color.White else Color(0xFFE2E8F0)
            )
        }
    }
}

@Composable
private fun Ps1FaceButton(
    symbol: String,
    accentColor: Color,
    isPressed: Boolean,
    modifier: Modifier = Modifier,
    onPressedChange: (Boolean) -> Unit
) {
    Box(
        modifier = modifier
            .size(39.dp)
            .clip(CircleShape)
            .background(if (isPressed) accentColor else Color(0xFF1F2937))
            .border(
                width = if (isPressed) 2.dp else 1.5.dp,
                color = if (isPressed) Color.White else accentColor.copy(alpha = 0.85f),
                shape = CircleShape
            )
            .pointerInput(symbol) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        onPressedChange(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPressedChange(false)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (isPressed) Color.White else accentColor
        )
    }
}

@Composable
private fun GamepadSliderItem(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    isDark: Boolean,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = TajawalFontFamily,
                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
            )
            Text(
                text = valueLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF2563EB)
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF2563EB),
                activeTrackColor = Color(0xFF2563EB),
                inactiveTrackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
            )
        )
    }
}

@Composable
private fun Ps1CatalogOverlayDialog(
    games: List<Ps1GameItem>,
    isLoading: Boolean,
    errorText: String,
    downloadProgressMap: Map<String, Int>,
    downloadBytesMap: Map<String, Pair<Long, Long>>,
    activeIds: Set<String>,
    isDark: Boolean,
    onRefresh: () -> Unit,
    onDownload: (Ps1GameItem) -> Unit,
    onCancelDownload: (String) -> Unit,
    onPlayDownloaded: (Ps1GameItem) -> Unit,
    onDeleteDownloaded: (Ps1GameItem) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("الكل") }

    val categories = remember(games) {
        listOf("الكل") + games.map { it.category }.filter { it.isNotBlank() }.distinct()
    }

    val filtered = remember(games, searchQuery, selectedCategory) {
        val q = searchQuery.trim()
        games.filter { g ->
            (selectedCategory == "الكل" || g.category == selectedCategory) &&
                (q.isEmpty() || g.title.contains(q, true) || g.description.contains(q, true) || g.category.contains(q, true))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = AppSettingsManager.composeRoomSecurePolicy()
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = if (isDark) DarkBackground else Color(0xFFF3F7FE),
                border = BorderStroke(1.2.dp, if (isDark) DarkBorder else Color(0xFFBFDBFE)),
                shadowElevation = 18.dp,
                modifier = Modifier
                    .fillMaxWidth(0.96f)
                    .fillMaxHeight(0.92f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF1D4ED8)))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Storefront, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                            Column {
                                Text(
                                    text = "متجر الألعاب",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                )
                                Text(
                                    text = "الألعاب المضافة من لوحة الأدمن (${games.size})",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = onRefresh,
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(if (isDark) DarkSurface else Color.White, CircleShape)
                                    .border(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), CircleShape)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(if (isDark) DarkSurface else Color.White, CircleShape)
                                    .border(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), CircleShape)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = if (isDark) DarkTextPrimary else Color(0xFF334155), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Search bar
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontSize = 13.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                ),
                                cursorBrush = SolidColor(Color(0xFF2563EB)),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text("ابحث عن اسم اللعبة...", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF94A3B8))
                                    }
                                    inner()
                                }
                            )
                            if (searchQuery.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "مسح",
                                    tint = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                    modifier = Modifier.size(16.dp).clickable { searchQuery = "" }
                                )
                            }
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(categories) { cat ->
                            val active = cat == selectedCategory
                            Surface(
                                onClick = { selectedCategory = cat },
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                                border = BorderStroke(1.dp, if (active) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE)))
                            ) {
                                Text(
                                    text = cat,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (active) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    if (errorText.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFFEF2F2),
                            border = BorderStroke(1.dp, Color(0xFFFECACA)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorText,
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFFB91C1C),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    when {
                        isLoading && games.isEmpty() -> {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator(color = Color(0xFF2563EB), strokeWidth = 3.dp)
                                    Text("جاري جلب قائمة الألعاب...", fontFamily = TajawalFontFamily, fontSize = 12.5.sp, color = if (isDark) DarkTextSecondary else Color(0xFF64748B))
                                }
                            }
                        }

                        filtered.isEmpty() -> {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(24.dp)) {
                                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(46.dp))
                                    Text(
                                        text = if (games.isEmpty()) "لم تتم إضافة ألعاب من تطبيق الأدمن بعد" else "لا توجد ألعاب مطابقة لبحثك",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = "يمكن للمدير رفع وإضافة الألعاب عبر تطبيق الأدمن المستقل لتظهر هنا فوراً.",
                                        fontSize = 11.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    OutlinedButton(
                                        onClick = onRefresh,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0xFF2563EB))
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("تحديث القائمة الآن", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB))
                                    }
                                }
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                items(filtered, key = { it.id }) { game ->
                                    val isDownloading = activeIds.contains(game.id)
                                    val progressPct = downloadProgressMap[game.id] ?: 0
                                    val bytesPair = downloadBytesMap[game.id]
                                    val isDownloaded = game.isDownloaded && game.localPath.isNotBlank() && File(game.localPath).exists()

                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (isDark) DarkSurface else Color.White,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isDownloaded) Color(0xFF22C55E).copy(alpha = 0.55f) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                        ),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 78.dp, height = 78.dp)
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(Color(0xFF0F172A)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (game.coverUrl.isNotBlank()) {
                                                        AsyncImage(
                                                            model = game.coverUrl,
                                                            contentDescription = game.title,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    } else {
                                                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(32.dp))
                                                    }
                                                }

                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = game.title,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (game.description.isNotBlank()) {
                                                        Text(
                                                            text = game.description,
                                                            fontSize = 10.5.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)
                                                        ) {
                                                            Text(
                                                                text = game.category,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = Color(0xFF2563EB),
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                        Text(
                                                            text = Ps1GamesManager.formatFileSize(game.fileSize),
                                                            fontSize = 10.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                                                        )
                                                    }
                                                }
                                            }

                                            if (isDownloading) {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    LinearProgressIndicator(
                                                        progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                                                        color = Color(0xFF2563EB),
                                                        trackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE),
                                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                                                    )
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        val progressText = if (bytesPair != null && bytesPair.second > 0L) {
                                                            "$progressPct% • ${Ps1GamesManager.formatFileSize(bytesPair.first)} / ${Ps1GamesManager.formatFileSize(bytesPair.second)}"
                                                        } else {
                                                            "جاري التحميل... ${if (bytesPair != null) Ps1GamesManager.formatFileSize(bytesPair.first) else ""}"
                                                        }
                                                        Text(progressText, fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB), fontWeight = FontWeight.Bold)
                                                        TextButton(
                                                            onClick = { onCancelDownload(game.id) },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                                        ) {
                                                            Text("إلغاء", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = Color(0xFFDC2626))
                                                        }
                                                    }
                                                }
                                            } else if (isDownloaded) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Button(
                                                        onClick = { onPlayDownloaded(game) },
                                                        shape = RoundedCornerShape(12.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                                        modifier = Modifier.weight(1f).height(38.dp)
                                                    ) {
                                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(5.dp))
                                                        Text("تم التحميل • تشغيل", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                                                    }
                                                    OutlinedButton(
                                                        onClick = { onDeleteDownloaded(game) },
                                                        shape = RoundedCornerShape(12.dp),
                                                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                                        modifier = Modifier.height(38.dp)
                                                    ) {
                                                        Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFDC2626), modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            } else {
                                                Button(
                                                    onClick = { onDownload(game) },
                                                    shape = RoundedCornerShape(12.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                                    modifier = Modifier.fillMaxWidth().height(38.dp)
                                                ) {
                                                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("تحميل إلى منصة الألعاب", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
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
    }
}
