package com.almahala.netplay.ui.compose

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Base64
import android.view.PixelCopy
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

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
    var roomHostId by remember(roomId) {
        mutableStateOf(
            Ps1GamesManager.loadRoomsLocally(context)
                .firstOrNull { it.roomId.equals(roomId, ignoreCase = true) }
                ?.hostId.orEmpty()
        )
    }
    var grantedVideoControl by remember(roomId) { mutableStateOf(false) }
    var grantedModerator by remember(roomId) { mutableStateOf(false) }

    val isRoomCreator = roomHostId.isNotBlank() && roomHostId.equals(currentUserId, ignoreCase = true)
    val isHost = !isStealthMode && (isAppOwner || isRoomCreator)
    val canControlGameRoom = !isStealthMode && (isHost || isAppOwner || grantedModerator)
    val zegoAudioRoomId = remember(roomId) { roomId.trim().ifBlank { "ps1_main_arcade" } }
    val remoteProtectedRoomUsers = remember(roomId) { mutableStateMapOf<String, Boolean>() }

    // Real-time Netplay P1 / P2 Player Slots & Exact Sync State
    var p1UserId by remember(roomId) { mutableStateOf("") }
    var p1UserName by remember(roomId) { mutableStateOf("") }
    var p2UserId by remember(roomId) { mutableStateOf("") }
    var p2UserName by remember(roomId) { mutableStateOf("") }
    var syncedRemoteGame by remember(roomId) { mutableStateOf<Ps1GameItem?>(null) }
    var syncStatusLabel by remember(roomId) { mutableStateOf("") }
    var pendingAutoLaunchGameId by remember(roomId) { mutableStateOf<String?>(null) }
    var isHostGamePaused by remember(roomId) { mutableStateOf(false) }
    var mirrorFrameBitmap by remember(roomId) { mutableStateOf<ImageBitmap?>(null) }
    var hasExactStateSync by remember(roomId) { mutableStateOf(false) }

    val myPlayerSlot = when {
        p1UserId.isNotBlank() && p1UserId.equals(currentUserId, ignoreCase = true) -> 1
        p2UserId.isNotBlank() && p2UserId.equals(currentUserId, ignoreCase = true) -> 2
        else -> 0
    }

    // Lock-free atomic state shared with dedicated 60 FPS emulation thread & WS reader thread
    val isHostRef = remember(roomId) { AtomicBoolean(isHost) }
    val canControlGameRef = remember(roomId) { AtomicBoolean(canControlGameRoom) }
    val mySlotRef = remember(roomId) { AtomicInteger(myPlayerSlot) }
    val remoteP1MaskRef = remember(roomId) { AtomicInteger(0) }
    val remoteP2MaskRef = remember(roomId) { AtomicInteger(0) }
    val emuFrameCounter = remember(roomId) { AtomicLong(0L) }
    val hostFrameRef = remember(roomId) { AtomicLong(0L) }
    val hostFrameReceivedAtMs = remember(roomId) { AtomicLong(0L) }
    val isGamePausedRef = remember(roomId) { AtomicBoolean(false) }
    val isSyncingStateRef = remember(roomId) { AtomicBoolean(false) }
    val isEmuLoopAliveRef = remember(roomId) { AtomicBoolean(false) }
    val isSnapshotInFlightRef = remember(roomId) { AtomicBoolean(false) }
    val isApplyingStateRef = remember(roomId) { AtomicBoolean(false) }
    val isDecodingMirrorRef = remember(roomId) { AtomicBoolean(false) }
    val forceNextStateSyncRef = remember(roomId) { AtomicBoolean(true) }
    val lastAppliedCrcRef = remember(roomId) { AtomicLong(-1L) }
    val lastAutoResyncMsRef = remember(roomId) { AtomicLong(0L) }
    val lastHostSnapshotMsRef = remember(roomId) { AtomicLong(0L) }
    val lastHostSnapshotTargetRef = remember(roomId) { AtomicReference("") }
    val needMirrorFramesUntilMs = remember(roomId) { AtomicLong(0L) }
    val isGameRunningRef = remember(roomId) { AtomicBoolean(false) }
    val runningGameIdRef = remember(roomId) { AtomicReference("") }
    val localInputSeqRef = remember(roomId) { AtomicLong(0L) }
    val lastRemoteP1SeqRef = remember(roomId) { AtomicLong(0L) }
    val lastRemoteP2SeqRef = remember(roomId) { AtomicLong(0L) }
    val lastRemoteP1AtMsRef = remember(roomId) { AtomicLong(0L) }
    val lastRemoteP2AtMsRef = remember(roomId) { AtomicLong(0L) }
    val liveRttMsRef = remember(roomId) { AtomicLong(0L) }
    val lastAppliedStateIdRef = remember(roomId) { AtomicReference("") }
    val hasInputSinceSnapshotRef = remember(roomId) { AtomicBoolean(false) }
    val isBinaryStateDownloadInFlightRef = remember(roomId) { AtomicBoolean(false) }
    val hostSurfaceRef = remember(roomId) { arrayOfNulls<WeakReference<GameSurfaceView>>(1) }
    val syncSocketHolder = remember(roomId) { arrayOfNulls<MoviesSyncWebSocket>(1) }

    SideEffect {
        isHostRef.set(isHost)
        canControlGameRef.set(canControlGameRoom)
        mySlotRef.set(myPlayerSlot)
        isGamePausedRef.set(isHostGamePaused)
    }

    // UI Tabs & Dialogs (Guests start on CHAT; Games/Store tab is strictly locked for non-Host/non-Moderator)
    var activeSubTab by remember(roomId) {
        mutableStateOf(if (canControlGameRoom) Ps1RoomSubTab.PLATFORM else Ps1RoomSubTab.CHAT)
    }
    var isPlayerExpanded by remember(roomId) { mutableStateOf(false) }
    var isFullscreenPlay by remember(roomId) { mutableStateOf(false) }
    var isFullscreenFillScreen by remember(roomId) { mutableStateOf(FullscreenHudPrefs.fillScreen(context)) }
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
    val downloadErrorMap = remember { mutableStateMapOf<String, String>() }
    val downloadAutoRetrySet = remember { mutableStateMapOf<String, Boolean>() }
    val activeDownloadCalls = remember { mutableStateMapOf<String, Call>() }

    // Embedded Multi-Console Core & Virtual Controller State
    var emulatorConfig by remember { mutableStateOf(Ps1GamesManager.getCachedEmulatorConfig(context)) }
    val emulatorsList = remember { mutableStateListOf<EmulatorPlatform>().apply { addAll(Ps1GamesManager.getCachedEmulators(context)) } }
    val coreManager = remember { CoreManager(context.applicationContext) }
    val audioPlayer = remember { PS1AudioPlayer() }
    val gamepadManager = remember { GamepadManager() }

    var isEmulatorLoading by remember { mutableStateOf(false) }
    var loadingStatusText by remember { mutableStateOf("جاري تجهيز المحاكي...") }
    var isGameRunning by remember { mutableStateOf(false) }
    var runningGameId by remember { mutableStateOf<String?>(null) }
    var emulatorErrorText by remember { mutableStateOf("") }
    LaunchedEffect(roomId) {
        val lastPs2Report = withContext(Dispatchers.IO) { coreManager.readLastPs2CrashReport() }
        if (!lastPs2Report.isNullOrBlank() && emulatorErrorText.isBlank()) {
            emulatorErrorText = lastPs2Report
        }
    }
    var isGameMuted by remember { mutableStateOf(false) }
    var gameVolume by remember { mutableFloatStateOf(emulatorConfig.defaultVolume.coerceIn(0f, 1f)) }

    // Gamepad & Video Quality Customization State (persisted across sessions)
    var showTouchControls by remember { mutableStateOf(GameControlPrefs.getShowTouch(context)) }
    var dpadScale by remember { mutableFloatStateOf(GameControlPrefs.getDpadScale(context)) }
    var actionScale by remember { mutableFloatStateOf(GameControlPrefs.getActionScale(context)) }
    var controlsAlpha by remember { mutableFloatStateOf(GameControlPrefs.getControlsAlpha(context)) }
    var hapticEnabled by remember { mutableStateOf(GameControlPrefs.getHaptic(context)) }
    var controllerStyle by remember {
        mutableStateOf(
            GameControlPrefs.getControllerStyle(context)
                ?: EmulatorControllerStyle.defaultForPlatform(selectedGame?.platform)
        )
    }
    var movementMode by remember { mutableStateOf(GameControlPrefs.getMovementMode(context)) }
    var videoQualityMode by remember { mutableIntStateOf(GameControlPrefs.getVideoQuality(context)) }
    var pspResScale by remember { mutableIntStateOf(GameControlPrefs.getPspResScale(context)) }
    var pspFrameSkip by remember { mutableIntStateOf(GameControlPrefs.getPspFrameSkip(context)) }
    var pspAniso by remember { mutableIntStateOf(GameControlPrefs.getPspAniso(context)) }
    var pspTexScale by remember { mutableIntStateOf(GameControlPrefs.getPspTexScale(context)) }
    var gameSpeedPercent by remember { mutableIntStateOf(GameControlPrefs.getGameSpeedPercent(context)) }
    val gameSpeedPercentRef = remember { AtomicInteger(gameSpeedPercent) }
    var ndsLayoutMode by remember { mutableIntStateOf(GameControlPrefs.getNdsLayoutMode(context)) }
    var ndsScreenGap by remember { mutableIntStateOf(GameControlPrefs.getNdsScreenGap(context)) }
    var ndsConsoleMode by remember { mutableIntStateOf(GameControlPrefs.getNdsConsoleMode(context)) }
    var ndsMicBlowing by remember { mutableStateOf(false) }
    var ndsLidClosed by remember { mutableStateOf(false) }
    val isNdsGameActive = remember(selectedGame?.platform, isGameRunning) {
        val p = selectedGame?.platform?.trim()?.lowercase().orEmpty()
        p == "nds" || p == "ds" || p == "nds_desmume" || (isGameRunning && NativeCoreBridge.safeIsNdsCore())
    }
    var panelTouchMask by remember { mutableIntStateOf(0) }
    val fullscreenTouchButtons = remember { mutableStateMapOf<Int, Boolean>() }
    var fullscreenDirectionMask by remember { mutableIntStateOf(0) }
    var isEditingGamepadLayout by remember { mutableStateOf(false) }
    var gamepadLayoutRev by remember { mutableIntStateOf(0) }

    LaunchedEffect(videoQualityMode) {
        GameControlPrefs.setVideoQuality(context, videoQualityMode)
        NativeCoreBridge.safeSetVideoQuality(videoQualityMode)
    }

    LaunchedEffect(pspResScale, pspFrameSkip, pspAniso, pspTexScale, gameSpeedPercent) {
        gameSpeedPercentRef.set(gameSpeedPercent.coerceIn(60, 100))
        GameControlPrefs.setPspResScale(context, pspResScale)
        GameControlPrefs.setPspFrameSkip(context, pspFrameSkip)
        GameControlPrefs.setPspAniso(context, pspAniso)
        GameControlPrefs.setPspTexScale(context, pspTexScale)
        GameControlPrefs.setGameSpeedPercent(context, gameSpeedPercent)
        NativeCoreBridge.safeSetPspOptions(pspResScale, pspFrameSkip, pspAniso, pspTexScale)
        withContext(Dispatchers.IO) {
            coreManager.writeManagedPpssppIni(
                ctx = context,
                resScaleOverride = pspResScale,
                frameSkipOverride = pspFrameSkip,
                anisoOverride = pspAniso,
                texScaleOverride = pspTexScale,
                speedPercentOverride = gameSpeedPercent
            )
        }
    }

    LaunchedEffect(ndsLayoutMode, ndsScreenGap, ndsConsoleMode, ndsMicBlowing, ndsLidClosed, isGameRunning) {
        GameControlPrefs.setNdsLayoutMode(context, ndsLayoutMode)
        GameControlPrefs.setNdsScreenGap(context, ndsScreenGap)
        GameControlPrefs.setNdsConsoleMode(context, ndsConsoleMode)
        NativeCoreBridge.safeSetNdsOptions(
            layoutMode = ndsLayoutMode,
            screenGap = ndsScreenGap,
            consoleMode = ndsConsoleMode,
            micBlow = ndsMicBlowing,
            lidClosed = ndsLidClosed
        )
    }

    LaunchedEffect(selectedGame?.platform) {
        val plat = selectedGame?.platform
        if (!plat.isNullOrBlank()) {
            val matched = EmulatorControllerStyle.defaultForPlatform(plat)
            controllerStyle = matched
            GameControlPrefs.setControllerStyle(context, matched)
        }
    }

    LaunchedEffect(panelTouchMask) {
        gamepadManager.updateTouchMask(panelTouchMask)
    }

    val voiceDuckFactor = ZegoCallManager.mediaDuckFactorState
    LaunchedEffect(gameVolume, isGameMuted, isGameRunning, voiceDuckFactor) {
        if (isGameRunning) {
            val effVol = if (isGameMuted) 0f else (gameVolume * voiceDuckFactor).coerceIn(0f, 1f)
            audioPlayer.setVolume(effVol)
            audioPlayer.setMuted(isGameMuted || voiceDuckFactor <= 0.005f)
        }
    }

    LaunchedEffect(isGameRunning, runningGameId) {
        isGameRunningRef.set(isGameRunning)
        runningGameIdRef.set(runningGameId.orEmpty())
    }

    // Sync native fill-screen mode (edge-to-edge zero black sidebars in fullscreen landscape)
    LaunchedEffect(isFullscreenPlay, isGameRunning, isFullscreenFillScreen) {
        NativeCoreBridge.safeSetFillScreenMode(isFullscreenPlay && isGameRunning && isFullscreenFillScreen)
    }
    DisposableEffect(Unit) {
        onDispose { NativeCoreBridge.safeSetFillScreenMode(false) }
    }

    // Dedicated real-time core-FPS-locked emulation thread (fixes PAL/NTSC 50/60 Hz & eliminates catch-up bursts)
    DisposableEffect(isGameRunning) {
        if (!isGameRunning) {
            isEmuLoopAliveRef.set(false)
            return@DisposableEffect onDispose { }
        }
        isEmuLoopAliveRef.set(true)
        val isPs2Run = coreManager.getLoadedCoreId().equals("ps2", ignoreCase = true)
        val emuThread = Thread(null, {
            runCatching {
                // Keep Play! PS2 JIT/shader compilation from starving the main UI thread into an ANR
                Process.setThreadPriority(
                    if (isPs2Run) Process.THREAD_PRIORITY_DEFAULT else Process.THREAD_PRIORITY_URGENT_DISPLAY
                )
            }
            var coreFps = NativeCoreBridge.safeGetCoreFps().coerceIn(24.0, 60.1)
            var lastSpeedPct = gameSpeedPercentRef.get().coerceIn(60, 100)
            var effectiveFps = (coreFps * (lastSpeedPct / 100.0)).coerceIn(20.0, 60.1)
            var frameNanos = (1_000_000_000.0 / effectiveFps).toLong()
            var fpsRefreshCounter = 0
            var nextFrame = System.nanoTime()
            var lastSentMask = -1
            var heartbeatTick = 0L
            while (isEmuLoopAliveRef.get() && !Thread.currentThread().isInterrupted) {
                if (isSyncingStateRef.get()) {
                    LockSupport.parkNanos(2_000_000L)
                    nextFrame = System.nanoTime()
                    continue
                }
                if (isGamePausedRef.get()) {
                    // Exact freeze on same paused frame across Host and all Guests
                    LockSupport.parkNanos(12_000_000L)
                    nextFrame = System.nanoTime()
                    continue
                }

                // Instant mid-match speed lock updates (fixes fast PES/FIFA PSP football games!)
                val currentSpeedPct = gameSpeedPercentRef.get().coerceIn(60, 100)
                if (currentSpeedPct != lastSpeedPct) {
                    lastSpeedPct = currentSpeedPct
                    effectiveFps = (coreFps * (lastSpeedPct / 100.0)).coerceIn(20.0, 60.1)
                    frameNanos = (1_000_000_000.0 / effectiveFps).toLong()
                    nextFrame = System.nanoTime()
                }

                // Periodically refresh core FPS (handles cores that finalize PAL 50Hz / NTSC 59.94Hz after boot)
                if (++fpsRefreshCounter >= 30) {
                    fpsRefreshCounter = 0
                    val freshFps = NativeCoreBridge.safeGetCoreFps().coerceIn(24.0, 60.1)
                    if (kotlin.math.abs(freshFps - coreFps) > 0.25) {
                        coreFps = freshFps
                        effectiveFps = (coreFps * (lastSpeedPct / 100.0)).coerceIn(20.0, 60.1)
                        frameNanos = (1_000_000_000.0 / effectiveFps).toLong()
                        nextFrame = System.nanoTime()
                    }
                }

                val isAuthoritativeHost = isHostRef.get()
                val localFrameBefore = emuFrameCounter.get()
                val remoteHostFrame = hostFrameRef.get()
                val remoteHostAtMs = hostFrameReceivedAtMs.get()
                var adaptiveFrameOffsetNanos = 0L
                if (!isAuthoritativeHost && remoteHostFrame > 0L && remoteHostAtMs > 0L) {
                    // Smooth time-extrapolated Host clock (eliminates stop-and-go freezing between heartbeats!)
                    val elapsedSinceHeartbeatMs = (System.currentTimeMillis() - remoteHostAtMs).coerceIn(0L, 1200L)
                    val estimatedHostFrame = remoteHostFrame + ((elapsedSinceHeartbeatMs * coreFps) / 1000.0).toLong()
                    val drift = localFrameBefore - estimatedHostFrame
                    when {
                        drift > 200L -> {
                            // Host restarted or reset frame counter -> snap counter & request fresh state instead of freezing forever
                            emuFrameCounter.set(estimatedHostFrame)
                            val nowMs = System.currentTimeMillis()
                            val lastReq = lastAutoResyncMsRef.get()
                            if (nowMs - lastReq >= 2500L && lastAutoResyncMsRef.compareAndSet(lastReq, nowMs)) {
                                forceNextStateSyncRef.set(true)
                                syncSocketHolder[0]?.requestNetplayResync()
                            }
                        }
                        drift > 36L -> {
                            // Significantly ahead of Host -> brief gentle wait (never 450ms hard freeze)
                            LockSupport.parkNanos(10_000_000L)
                            nextFrame = System.nanoTime()
                            continue
                        }
                        drift > 6L -> adaptiveFrameOffsetNanos = 2_000_000L // subtly slower (~53 FPS) to match Host
                        drift < -6L && drift >= -55L -> adaptiveFrameOffsetNanos = -1_500_000L // subtly faster to catch up
                        drift < -55L -> {
                            // Truly ~1s behind Host -> request throttled resync
                            val nowMs = System.currentTimeMillis()
                            val lastReq = lastAutoResyncMsRef.get()
                            if (nowMs - lastReq >= 6000L && lastAutoResyncMsRef.compareAndSet(lastReq, nowMs)) {
                                forceNextStateSyncRef.set(true)
                                syncSocketHolder[0]?.requestNetplayResync()
                            }
                        }
                    }
                }

                val frameIdx = emuFrameCounter.incrementAndGet()
                val localMask = gamepadManager.getCurrentInputMask()
                val slot = mySlotRef.get()
                val hostMode = isHostRef.get()
                val effectiveSendSlot = when {
                    slot == 1 || slot == 2 -> slot
                    hostMode -> 1
                    else -> 0
                }
                // Dead-man safety: release stuck remote inputs if peer dropped packet/disconnected >2.5s ago
                val nowInputMs = System.currentTimeMillis()
                val safeRemoteP1 = if (remoteP1MaskRef.get() != 0 && (nowInputMs - lastRemoteP1AtMsRef.get()) > 2500L) {
                    remoteP1MaskRef.set(0); 0
                } else remoteP1MaskRef.get()
                val safeRemoteP2 = if (remoteP2MaskRef.get() != 0 && (nowInputMs - lastRemoteP2AtMsRef.get()) > 2500L) {
                    remoteP2MaskRef.set(0); 0
                } else remoteP2MaskRef.get()

                val p1Mask: Int
                val p2Mask: Int
                when (effectiveSendSlot) {
                    1 -> {
                        p1Mask = localMask
                        p2Mask = safeRemoteP2
                    }
                    2 -> {
                        p1Mask = safeRemoteP1
                        p2Mask = localMask
                    }
                    else -> {
                        p1Mask = safeRemoteP1
                        p2Mask = safeRemoteP2
                    }
                }

                // Instant change-driven monotonic relay + low-frequency hold heartbeat
                if (effectiveSendSlot == 1 || effectiveSendSlot == 2) {
                    val changed = localMask != lastSentMask
                    val shouldSend = changed || (localMask != 0 && (frameIdx - heartbeatTick) >= 6L)
                    if (shouldSend) {
                        lastSentMask = localMask
                        heartbeatTick = frameIdx
                        if (changed) hasInputSinceSnapshotRef.set(true)
                        val seq = localInputSeqRef.incrementAndGet()
                        syncSocketHolder[0]?.sendNetplayInput(effectiveSendSlot, localMask, frameIdx, seq)
                    }
                }

                NativeCoreBridge.safeRunFrame(p1Mask, p2Mask)

                if (isPs2Run && (frameIdx <= 30L || frameIdx % 20L == 0L)) {
                    val coreErr = NativeCoreBridge.lastError()
                    if (coreErr.isNotBlank()) {
                        isEmuLoopAliveRef.set(false)
                        coroutineScope.launch(Dispatchers.Main) {
                            runCatching { audioPlayer.stop() }
                            isGameRunning = false
                            emulatorErrorText = coreErr
                        }
                        break
                    }
                }

                nextFrame += (frameNanos + adaptiveFrameOffsetNanos)
                val remaining = nextFrame - System.nanoTime()
                if (remaining > 500_000L) {
                    LockSupport.parkNanos(remaining)
                } else if (remaining < -frameNanos) {
                    // Reset clock immediately on lag so the emulator never fires fast-forward catch-up bursts
                    nextFrame = System.nanoTime()
                }
            }
        }, "AlMahala-EmuLoop", 4L * 1024L * 1024L)
        emuThread.isDaemon = true
        emuThread.start()
        onDispose {
            isEmuLoopAliveRef.set(false)
            runCatching { emuThread.interrupt() }
        }
    }

    fun sendHostStateSnapshot(targetUserId: String = "", force: Boolean = false) {
        val gId = runningGameIdRef.get().ifBlank { runningGameId.orEmpty() }
        if (gId.isBlank() || !isHostRef.get() || !isGameRunningRef.get()) return
        // Play! PS2 savestates are too large and invoke GL FlushMailBox off EGL thread -> keep live visual mirror instead
        if (coreManager.getLoadedCoreId().equals("ps2", ignoreCase = true)) {
            needMirrorFramesUntilMs.set(System.currentTimeMillis() + 15_000L)
            return
        }
        val nowMs = System.currentTimeMillis()
        val prevMs = lastHostSnapshotMsRef.get()
        val prevTarget = lastHostSnapshotTargetRef.get()
        val isNewGuest = targetUserId.isNotBlank() && !targetUserId.equals(prevTarget, ignoreCase = true)
        val minCooldown = when {
            force -> 0L
            isNewGuest -> 800L // Never drop a late-joining guest!
            else -> 2800L
        }
        if ((nowMs - prevMs) < minCooldown) return
        if (!isSnapshotInFlightRef.compareAndSet(false, true)) return
        lastHostSnapshotMsRef.set(nowMs)
        lastHostSnapshotTargetRef.set(targetUserId)
        val capturedFrame = emuFrameCounter.get()
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val rawState = NativeCoreBridge.safeSaveState()
                if (rawState == null || rawState.isEmpty()) {
                    needMirrorFramesUntilMs.set(System.currentTimeMillis() + 15_000L)
                    return@launch
                }
                val crc = CRC32().apply { update(rawState) }.value
                val crcHex = java.lang.Long.toHexString(crc)
                val baos = ByteArrayOutputStream()
                GZIPOutputStream(baos).use { gz -> gz.write(rawState) }
                val compressed = baos.toByteArray()
                if (compressed.isEmpty() || compressed.size > 12_000_000) {
                    needMirrorFramesUntilMs.set(System.currentTimeMillis() + 15_000L)
                    return@launch
                }
                hasInputSinceSnapshotRef.set(false)
                // Always upload raw binary snapshot to DO RAM hub (bypasses Cloudflare's 1 MiB WS frame limit & enables instant late-join!)
                syncSocketHolder[0]?.uploadBinaryNetplayState(
                    gameId = gId,
                    compressedBytes = compressed,
                    isGzipped = true,
                    frameSeq = capturedFrame,
                    crc32Hex = crcHex,
                    targetUserId = targetUserId
                ) { ok ->
                    if (!ok && compressed.size > 420_000) {
                        needMirrorFramesUntilMs.set(System.currentTimeMillis() + 15_000L)
                    }
                }
                // Dual-path fast lane: tiny cores (<= 420KB compressed) also fly over WS directly in <30ms!
                if (compressed.size <= 420_000) {
                    val b64 = Base64.encodeToString(compressed, Base64.NO_WRAP)
                    syncSocketHolder[0]?.sendNetplayStateSync(
                        gameId = gId,
                        stateBase64 = b64,
                        isGzipped = true,
                        frameSeq = capturedFrame,
                        targetUserId = targetUserId
                    )
                }
                lastAppliedCrcRef.set(crc)
            } catch (_: Throwable) {
            } finally {
                isSnapshotInFlightRef.set(false)
            }
        }
    }

    // Live RTT calibration ping every 3 seconds (measures real network round-trip time!)
    LaunchedEffect(roomId) {
        while (true) {
            syncSocketHolder[0]?.sendSyncPing()
            delay(3000)
        }
    }

    // Host authoritative lightweight clock heartbeat every 250ms + periodic silent drift auto-heal every ~6s
    LaunchedEffect(isGameRunning, isHost, runningGameId) {
        if (!isGameRunning || !isHost) return@LaunchedEffect
        var tick = 0
        while (isGameRunning && isHost) {
            val gId = runningGameIdRef.get()
            if (gId.isNotBlank()) {
                syncSocketHolder[0]?.sendNetplayHeartbeat(
                    gameId = gId,
                    frameSeq = emuFrameCounter.get(),
                    isRunning = true,
                    isPaused = isGamePausedRef.get()
                )
                // Periodic soft drift auto-heal only when active inputs happened (zero idle hitch!)
                if (tick > 0 && tick % 24 == 0 && hasInputSinceSnapshotRef.get() &&
                    !coreManager.getLoadedCoreId().equals("ps2", ignoreCase = true)
                ) {
                    sendHostStateSnapshot(force = false)
                }
            }
            tick++
            delay(250)
        }
    }

    // Host live visual mirror captured directly from native emulator framebuffer (works on all APIs & immune to FLAG_SECURE/PixelCopy black frames)
    DisposableEffect(isGameRunning, isHost) {
        if (!isGameRunning || !isHost) {
            NativeCoreBridge.safeSetMirrorCaptureEnabled(false)
            return@DisposableEffect onDispose { }
        }
        val mirrorJob = coroutineScope.launch(Dispatchers.IO) {
            val dims = IntArray(2)
            val baos = ByteArrayOutputStream()
            var reusableBmp: Bitmap? = null
            var lastW = 0
            var lastH = 0
            var captureEnabled = false
            while (isGameRunningRef.get() && isHostRef.get()) {
                val shouldCapture = System.currentTimeMillis() < needMirrorFramesUntilMs.get()
                if (shouldCapture != captureEnabled) {
                    captureEnabled = shouldCapture
                    NativeCoreBridge.safeSetMirrorCaptureEnabled(shouldCapture)
                }
                if (shouldCapture) {
                    val gId = runningGameIdRef.get()
                    if (gId.isNotBlank()) {
                        try {
                            val rgb565Bytes = NativeCoreBridge.safeGrabMirrorFrameRgb565(dims)
                            val w = dims[0]
                            val h = dims[1]
                            if (rgb565Bytes != null && w > 0 && h > 0 && rgb565Bytes.size >= w * h * 2) {
                                if (reusableBmp == null || lastW != w || lastH != h) {
                                    runCatching { reusableBmp?.recycle() }
                                    reusableBmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                                    lastW = w
                                    lastH = h
                                }
                                val bmp = reusableBmp!!
                                val bb = java.nio.ByteBuffer.wrap(rgb565Bytes, 0, w * h * 2)
                                bb.rewind()
                                bmp.copyPixelsFromBuffer(bb)
                                baos.reset()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 45, baos)
                                val jpgBytes = baos.toByteArray()
                                if (jpgBytes.isNotEmpty() && jpgBytes.size <= 95_000) {
                                    val jpgB64 = Base64.encodeToString(jpgBytes, Base64.NO_WRAP)
                                    syncSocketHolder[0]?.sendNetplayFrameMirror(gId, jpgB64, emuFrameCounter.get())
                                }
                            }
                        } catch (_: Throwable) {}
                    }
                    delay(240)
                } else {
                    delay(500)
                }
            }
            NativeCoreBridge.safeSetMirrorCaptureEnabled(false)
            runCatching { reusableBmp?.recycle() }
        }
        onDispose {
            mirrorJob.cancel()
            NativeCoreBridge.safeSetMirrorCaptureEnabled(false)
        }
    }

    // Guest & Moderator auto-request live Host mirror while downloading or before exact savestate lock is achieved
    LaunchedEffect(isHost, isGameRunning, hasExactStateSync, syncedRemoteGame?.id) {
        if (isHost || isStealthMode) return@LaunchedEffect
        while (!isHost && (!isGameRunning || !hasExactStateSync) && syncedRemoteGame != null) {
            syncSocketHolder[0]?.requestNetplayMirror()
            delay(2000)
        }
    }

    fun isSameActiveGame(incomingGameId: String): Boolean {
        if (incomingGameId.isBlank()) return false
        val runningId = runningGameIdRef.get()
        if (runningId == incomingGameId) return true
        val remoteId = syncedRemoteGame?.id.orEmpty()
        if (remoteId.isNotBlank() && remoteId == incomingGameId) return true
        return false
    }

    fun applyRawCompressedStateBytes(gameId: String, compressedBytes: ByteArray, isGzipped: Boolean, frameSeq: Long, stateId: String = "") {
        if (isHostRef.get()) return
        if (!isGameRunningRef.get() || !isSameActiveGame(gameId)) return
        if (!isApplyingStateRef.compareAndSet(false, true)) return
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val nowMs = System.currentTimeMillis()
                val prevFrame = emuFrameCounter.get()
                val drift = if (frameSeq > 0L) kotlin.math.abs(prevFrame - frameSeq) else 0L
                val mustForce = forceNextStateSyncRef.get() || !hasExactStateSync || drift > 30L
                if (!mustForce) {
                    if (frameSeq > 0L) {
                        hostFrameRef.set(frameSeq)
                        hostFrameReceivedAtMs.set(nowMs)
                    }
                    return@launch
                }
                val rawBytes = if (isGzipped) {
                    GZIPInputStream(ByteArrayInputStream(compressedBytes)).use { it.readBytes() }
                } else {
                    compressedBytes
                }
                if (rawBytes.isEmpty()) return@launch
                val incomingCrc = CRC32().apply { update(rawBytes) }.value
                if (incomingCrc == lastAppliedCrcRef.get() && hasExactStateSync) {
                    forceNextStateSyncRef.set(false)
                    if (stateId.isNotBlank()) lastAppliedStateIdRef.set(stateId)
                    if (frameSeq > 0L) {
                        hostFrameRef.set(frameSeq)
                        hostFrameReceivedAtMs.set(System.currentTimeMillis())
                    }
                    return@launch
                }
                val isLargeJump = !hasExactStateSync || (frameSeq > 0L && drift > 20L)
                isSyncingStateRef.set(true)
                try {
                    val ok = NativeCoreBridge.safeLoadState(rawBytes)
                    if (ok) {
                        forceNextStateSyncRef.set(false)
                        lastAppliedCrcRef.set(incomingCrc)
                        if (stateId.isNotBlank()) lastAppliedStateIdRef.set(stateId)
                        if (frameSeq > 0L) {
                            emuFrameCounter.set(frameSeq)
                            hostFrameRef.set(frameSeq)
                            hostFrameReceivedAtMs.set(System.currentTimeMillis())
                        }
                        if (isLargeJump) {
                            NativeCoreBridge.safeResetAudio()
                        }
                        val rttNow = liveRttMsRef.get()
                        withContext(Dispatchers.Main) {
                            hasExactStateSync = true
                            mirrorFrameBitmap = null
                            syncStatusLabel = if (rttNow > 0L) "متزامن لحظياً ✓ • ${rttNow}ms" else "متزامن لحظياً مع المضيف ✓"
                        }
                    }
                } finally {
                    isSyncingStateRef.set(false)
                }
            } catch (_: Throwable) {
                isSyncingStateRef.set(false)
            } finally {
                isApplyingStateRef.set(false)
            }
        }
    }

    fun applyIncomingStateSnapshot(gameId: String, stateBase64: String, isGzipped: Boolean, frameSeq: Long) {
        if (isHostRef.get()) return
        if (!isGameRunningRef.get() || !isSameActiveGame(gameId)) return
        val encoded = runCatching { Base64.decode(stateBase64, Base64.DEFAULT) }.getOrNull() ?: return
        applyRawCompressedStateBytes(gameId, encoded, isGzipped, frameSeq)
    }

    fun fetchAndApplyBinaryState(gameId: String, stateId: String, frameSeq: Long, crc32Hex: String) {
        if (isHostRef.get()) return
        if (!isGameRunningRef.get() || !isSameActiveGame(gameId)) return
        if (stateId.isNotBlank() && stateId == lastAppliedStateIdRef.get() && hasExactStateSync) return
        val crcVal = runCatching { java.lang.Long.parseLong(crc32Hex, 16) }.getOrDefault(-1L)
        if (crcVal > 0L && crcVal == lastAppliedCrcRef.get() && hasExactStateSync) return
        if (!isBinaryStateDownloadInFlightRef.compareAndSet(false, true)) return
        syncSocketHolder[0]?.downloadBinaryNetplayState(stateId) { ok, respGameId, respFrame, _, isGzip, bytes ->
            isBinaryStateDownloadInFlightRef.set(false)
            if (ok && bytes != null && bytes.isNotEmpty()) {
                val targetGameId = respGameId.ifBlank { gameId }
                val targetFrame = if (respFrame > 0L) respFrame else frameSeq
                applyRawCompressedStateBytes(targetGameId, bytes, isGzip, targetFrame, stateId)
            }
        }
    }

    fun applyIncomingFrameMirror(gameId: String, jpegBase64: String, frameSeq: Long) {
        if (isHostRef.get()) return
        if (frameSeq > 0L) {
            hostFrameRef.set(frameSeq)
            hostFrameReceivedAtMs.set(System.currentTimeMillis())
        }
        // Drop stale frames if previous JPEG is still decoding (prevents IO/UI stutter)
        if (!isDecodingMirrorRef.compareAndSet(false, true)) return
        coroutineScope.launch(Dispatchers.IO) {
            try {
                if (hasExactStateSync && isGameRunningRef.get()) return@launch
                val bytes = Base64.decode(jpegBase64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@launch
                val imgBmp = bmp.asImageBitmap()
                withContext(Dispatchers.Main) {
                    if (!isHost && (!isGameRunning || !hasExactStateSync) && (syncedRemoteGame == null || syncedRemoteGame?.id == gameId || runningGameId == gameId)) {
                        mirrorFrameBitmap = imgBmp
                    }
                }
            } catch (_: Throwable) {
            } finally {
                isDecodingMirrorRef.set(false)
            }
        }
    }

    fun broadcastCurrentSlots(newP1Id: String, newP1Name: String, newP2Id: String, newP2Name: String) {
        if (!canControlGameRef.get()) {
            Toast.makeText(context, "تعيين اللاعبين متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
            return
        }
        p1UserId = newP1Id
        p1UserName = newP1Name
        p2UserId = newP2Id
        p2UserName = newP2Name
        remoteP1MaskRef.set(0)
        remoteP2MaskRef.set(0)
        syncSocketHolder[0]?.broadcastNetplaySlots(newP1Id, newP1Name, newP2Id, newP2Name)
    }

    fun stopEmbeddedGame(broadcastStop: Boolean = true) {
        if (broadcastStop && !canControlGameRef.get()) {
            Toast.makeText(context, "لا يمكنك إيقاف اللعبة — يتطلب صلاحية إشراف من المضيف", Toast.LENGTH_SHORT).show()
            return
        }
        val prevGame = selectedGame
        isEmuLoopAliveRef.set(false)
        isGameRunning = false
        isHostGamePaused = false
        isGamePausedRef.set(false)
        hasExactStateSync = false
        lastAppliedCrcRef.set(-1L)
        hostFrameRef.set(0L)
        hostFrameReceivedAtMs.set(0L)
        forceNextStateSyncRef.set(true)
        isFullscreenPlay = false
        runningGameId = null
        panelTouchMask = 0
        remoteP1MaskRef.set(0)
        remoteP2MaskRef.set(0)
        gamepadManager.updateTouchMask(0)
        if (broadcastStop && canControlGameRef.get()) {
            mirrorFrameBitmap = null
            syncSocketHolder[0]?.broadcastNetplayGame(
                gameId = prevGame?.id.orEmpty(),
                title = prevGame?.title.orEmpty(),
                platform = prevGame?.platform ?: "ps1",
                romUrl = prevGame?.romUrl.orEmpty(),
                coverUrl = prevGame?.coverUrl.orEmpty(),
                fileName = prevGame?.fileName.orEmpty(),
                fileSize = prevGame?.fileSize ?: 0L,
                category = prevGame?.category ?: "كلاسيك",
                isRunning = false,
                isPaused = false,
                hostId = roomHostId.ifBlank { currentUserId }
            )
        }
        coroutineScope.launch(Dispatchers.IO) {
            runCatching { audioPlayer.stop() }
            runCatching { coreManager.unload() }
        }
    }

    fun togglePauseEmbeddedGame() {
        if (!canControlGameRef.get()) {
            Toast.makeText(context, "إيقاف أو استئناف اللعبة متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
            return
        }
        val g = selectedGame ?: return
        if (!isGameRunning) return
        val nextPaused = !isHostGamePaused
        isHostGamePaused = nextPaused
        isGamePausedRef.set(nextPaused)
        audioPlayer.setMuted(if (nextPaused) true else isGameMuted)
        syncSocketHolder[0]?.broadcastNetplayGame(
            gameId = g.id,
            title = g.title,
            platform = g.platform,
            romUrl = g.romUrl,
            coverUrl = g.coverUrl,
            fileName = g.fileName,
            fileSize = g.fileSize,
            category = g.category,
            isRunning = true,
            isPaused = nextPaused,
            hostId = roomHostId.ifBlank { currentUserId }
        )
        sendHostStateSnapshot(force = true)
    }

    fun restartEmbeddedGame(fromRemoteSync: Boolean = false) {
        if (!fromRemoteSync && !canControlGameRef.get()) {
            Toast.makeText(context, "إعادة اللعبة متاحة للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
            return
        }
        val g = selectedGame ?: return
        if (!isGameRunning) return
        coroutineScope.launch(Dispatchers.IO) {
            isSyncingStateRef.set(true)
            try {
                NativeCoreBridge.safeResetGame()
                emuFrameCounter.set(0L)
                hostFrameRef.set(0L)
                hostFrameReceivedAtMs.set(0L)
                forceNextStateSyncRef.set(true)
                lastAppliedCrcRef.set(-1L)
                NativeCoreBridge.safeResetAudio()
            } finally {
                isSyncingStateRef.set(false)
            }
            withContext(Dispatchers.Main) {
                isHostGamePaused = false
                isGamePausedRef.set(false)
                audioPlayer.setMuted(isGameMuted)
                if (!fromRemoteSync && canControlGameRef.get()) {
                    syncSocketHolder[0]?.broadcastNetplayRestart(g.id, 0L)
                    delay(450)
                    sendHostStateSnapshot(force = true)
                    Toast.makeText(context, "تمت إعادة اللعبة للجميع", Toast.LENGTH_SHORT).show()
                } else if (fromRemoteSync) {
                    syncSocketHolder[0]?.requestNetplayResync()
                }
            }
        }
    }

    fun startEmbeddedGame(game: Ps1GameItem, fromRemoteSync: Boolean = false) {
        if (!fromRemoteSync && !canControlGameRef.get()) {
            Toast.makeText(context, "تشغيل أو تغيير اللعبة متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
            return
        }
        if (isEmulatorLoading) return
        if (!game.isDownloaded || game.localPath.isBlank() || !File(game.localPath).exists()) {
            if (!fromRemoteSync) {
                Toast.makeText(context, "يرجى تحميل اللعبة أولاً من متجر الألعاب", Toast.LENGTH_SHORT).show()
            }
            return
        }
        selectedGame = game
        emulatorErrorText = ""
        loadingStatusText = if (fromRemoteSync) "جاري مزامنة وتشغيل لعبة المضيف..." else "جاري تجهيز ملفات اللعبة..."
        isEmulatorLoading = true
        val targetPlatformId = game.platform.trim().lowercase().ifBlank { "ps1" }
        val matchedEmu = emulatorsList.firstOrNull { it.id.equals(targetPlatformId, true) }
            ?: Ps1GamesManager.getBuiltinEmulators().firstOrNull { it.id.equals(targetPlatformId, true) }
        val wasRunning = isGameRunning
        isEmuLoopAliveRef.set(false)
        isGameRunning = false
        isHostGamePaused = false
        isGamePausedRef.set(false)
        hasExactStateSync = false
        lastAppliedCrcRef.set(-1L)
        hostFrameRef.set(0L)
        hostFrameReceivedAtMs.set(0L)
        forceNextStateSyncRef.set(true)
        runningGameId = null
        remoteP1MaskRef.set(0)
        remoteP2MaskRef.set(0)
        coroutineScope.launch {
            val (loaded, errMsg) = withContext(Dispatchers.IO) {
                if (wasRunning) {
                    runCatching { audioPlayer.stop() }
                    runCatching { coreManager.unload() }
                }
                if (targetPlatformId == "ps1" || matchedEmu?.requiresBios == true) {
                    withContext(Dispatchers.Main) { loadingStatusText = "جاري فحص ملفات النظام (BIOS)..." }
                    Ps1GamesManager.ensurePs1BiosReadyBlocking(context)
                }
                val cfg = Ps1GamesManager.getCachedEmulatorConfig(context)
                val coreUrl = matchedEmu?.coreUrl?.takeIf { it.isNotBlank() }
                    ?: if (targetPlatformId == "ps1") cfg.coreUrl else ""
                val coreFile = matchedEmu?.coreFileName?.takeIf { it.isNotBlank() }
                    ?: if (targetPlatformId == "ps1") "pcsx_rearmed_libretro_android.so" else "${targetPlatformId}_libretro_android.so"
                val ok = coreManager.loadGame(
                    romPath = game.localPath,
                    customCoreUrl = coreUrl,
                    emulatorId = targetPlatformId,
                    coreFileName = coreFile,
                    onStatus = { status ->
                        coroutineScope.launch(Dispatchers.Main) {
                            loadingStatusText = status
                        }
                    }
                )
                ok to coreManager.getLastError()
            }
            isEmulatorLoading = false
            if (loaded) {
                val actualPlatform = coreManager.getLoadedCoreId().ifBlank { targetPlatformId }
                val effectiveGame = if (!actualPlatform.equals(game.platform, ignoreCase = true)) {
                    game.copy(platform = actualPlatform)
                } else game
                selectedGame = effectiveGame
                emuFrameCounter.set(0L)
                runningGameId = effectiveGame.id
                runningGameIdRef.set(effectiveGame.id)
                isGameRunning = true
                isGameRunningRef.set(true)
                if (!isHostRef.get()) {
                    hasExactStateSync = false
                    forceNextStateSyncRef.set(true)
                    lastAppliedCrcRef.set(-1L)
                    lastAppliedStateIdRef.set("")
                }
                if (emulatorConfig.audioEnabled) {
                    audioPlayer.setVolume(if (isGameMuted) 0f else gameVolume)
                    audioPlayer.setMuted(isGameMuted)
                    audioPlayer.start()
                }
                if (canControlGameRef.get() && !fromRemoteSync) {
                    if (isHostRef.get() && p1UserId.isBlank()) {
                        broadcastCurrentSlots(currentUserId, currentUserName, p2UserId, p2UserName)
                    }
                    syncSocketHolder[0]?.broadcastNetplayGame(
                        gameId = effectiveGame.id,
                        title = effectiveGame.title,
                        platform = actualPlatform,
                        romUrl = effectiveGame.romUrl,
                        coverUrl = effectiveGame.coverUrl,
                        fileName = effectiveGame.fileName,
                        fileSize = effectiveGame.fileSize,
                        category = effectiveGame.category,
                        isRunning = true,
                        isPaused = false,
                        hostId = roomHostId.ifBlank { currentUserId }
                    )
                    if (isHostRef.get()) {
                        if (!actualPlatform.equals("ps2", ignoreCase = true)) {
                            // Brief initial mirror window so guests see the screen instantly while downloading / loading
                            needMirrorFramesUntilMs.set(System.currentTimeMillis() + 12_000L)
                            syncStatusLabel = "أنت تبث اللعبة للغرفة الآن"
                            coroutineScope.launch {
                                delay(700)
                                if (isGameRunning && runningGameId == effectiveGame.id) {
                                    sendHostStateSnapshot(force = true)
                                }
                            }
                        } else {
                            // Let Play! finish compiling shaders cleanly before any lightweight mirror capture
                            needMirrorFramesUntilMs.set(System.currentTimeMillis() + 6_000L)
                            syncStatusLabel = "أنت تلعب PS2 — تم إيقاف المزامنة الثقيلة للحفاظ على الاستقرار"
                        }
                    } else {
                        // Moderator switched the room's game: stay synced with the single authoritative Host leader
                        syncedRemoteGame = effectiveGame
                        syncStatusLabel = "تم إرسال اللعبة للمضيف والغرفة — جاري المزامنة..."
                        coroutineScope.launch {
                            delay(1000)
                            syncSocketHolder[0]?.requestNetplayResync()
                        }
                    }
                } else if (fromRemoteSync) {
                    if (isHostRef.get()) {
                        needMirrorFramesUntilMs.set(System.currentTimeMillis() + 12_000L)
                        syncStatusLabel = "أنت تبث اللعبة للغرفة الآن"
                        // Broadcast confirmed actual platform if core auto-switched (e.g. ps1 -> genesis)
                        if (!actualPlatform.equals(game.platform, ignoreCase = true)) {
                            syncSocketHolder[0]?.broadcastNetplayGame(
                                gameId = effectiveGame.id,
                                title = effectiveGame.title,
                                platform = actualPlatform,
                                romUrl = effectiveGame.romUrl,
                                coverUrl = effectiveGame.coverUrl,
                                fileName = effectiveGame.fileName,
                                fileSize = effectiveGame.fileSize,
                                category = effectiveGame.category,
                                isRunning = true,
                                isPaused = false,
                                hostId = roomHostId.ifBlank { currentUserId }
                            )
                        }
                        if (!actualPlatform.equals("ps2", ignoreCase = true)) {
                            coroutineScope.launch {
                                delay(700)
                                if (isGameRunning && runningGameId == effectiveGame.id) {
                                    sendHostStateSnapshot(force = true)
                                }
                            }
                        }
                    } else {
                        syncStatusLabel = "جاري المزامنة الفورية مع المضيف..."
                        coroutineScope.launch {
                            delay(250)
                            // Immediately grab latest binary snapshot from DO hub if already published!
                            fetchAndApplyBinaryState(effectiveGame.id, "", 0L, "")
                            syncSocketHolder[0]?.requestNetplayResync()
                            syncSocketHolder[0]?.requestNetplayMirror()
                        }
                    }
                }
                Toast.makeText(context, "تم تشغيل «${effectiveGame.title}»", Toast.LENGTH_SHORT).show()
            } else {
                emulatorErrorText = errMsg.ifBlank { "تعذر تشغيل اللعبة. تأكد من صيغة الملف وجاهزية المحرك." }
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
        stopEmbeddedGame(broadcastStop = isHostRef.get())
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

    val startDownloadRef = remember(roomId) { arrayOfNulls<(Ps1GameItem, Boolean) -> Unit>(1) }

    fun handleRemoteGameBroadcast(
        gameId: String,
        title: String,
        platform: String,
        romUrl: String,
        coverUrl: String,
        fileName: String,
        fileSize: Long,
        category: String,
        isRunning: Boolean,
        isPaused: Boolean,
        hostId: String
    ) {
        val lastSender = syncSocketHolder[0]?.consumeNextNetplayGameSenderId().orEmpty()
        val isRemoteModCommand = lastSender.isNotBlank() && lastSender != "server" && !lastSender.equals(currentUserId, ignoreCase = true)
        if (isHostRef.get() && !isRemoteModCommand) return
        if (hostId.isNotBlank() && roomHostId.isBlank()) roomHostId = hostId
        if (!isRunning || gameId.isBlank()) {
            syncedRemoteGame = null
            pendingAutoLaunchGameId = null
            mirrorFrameBitmap = null
            hasExactStateSync = false
            hostFrameRef.set(0L)
            hostFrameReceivedAtMs.set(0L)
            forceNextStateSyncRef.set(true)
            isHostGamePaused = false
            isGamePausedRef.set(false)
            syncStatusLabel = ""
            if (isGameRunning) stopEmbeddedGame(broadcastStop = false)
            return
        }
        val pauseChanged = isPaused != isGamePausedRef.get()
        isHostGamePaused = isPaused
        isGamePausedRef.set(isPaused)
        if (pauseChanged) forceNextStateSyncRef.set(true)
        if (isGameRunning && runningGameId == gameId) {
            audioPlayer.setMuted(if (isPaused) true else isGameMuted)
            syncStatusLabel = if (isPaused) "المضيف أوقف اللعبة مؤقتاً" else if (hasExactStateSync) "متزامن تماماً مع المضيف ✓" else "جاري المزامنة..."
            return
        }
        val catalogMatch = catalogGames.firstOrNull {
            it.id == gameId ||
                (fileName.isNotBlank() && it.fileName.equals(fileName, ignoreCase = true)) ||
                it.title.equals(title, ignoreCase = true)
        }
        val resolvedFileName = fileName.ifBlank { catalogMatch?.fileName.orEmpty() }
        val resolvedFileSize = if (fileSize > 0L) fileSize else (catalogMatch?.fileSize ?: 0L)
        val resolvedTitle = Ps1GamesManager.cleanDisplayTitle(title.ifBlank { catalogMatch?.title ?: "لعبة" })
        val resolvedPlatform = Ps1GamesManager.detectGamePlatform(
            fileName = resolvedFileName.ifBlank { resolvedTitle },
            fileSize = resolvedFileSize,
            declaredPlatform = platform.ifBlank { catalogMatch?.platform ?: "ps1" }
        )
        val remoteGame = Ps1GameItem(
            id = gameId,
            title = resolvedTitle.ifBlank { "لعبة" },
            description = catalogMatch?.description.orEmpty(),
            coverUrl = coverUrl.ifBlank { catalogMatch?.coverUrl.orEmpty() },
            romUrl = romUrl.ifBlank { catalogMatch?.romUrl.orEmpty() },
            fileName = resolvedFileName,
            fileSize = resolvedFileSize,
            category = category.ifBlank { catalogMatch?.category ?: "كلاسيك" },
            platform = resolvedPlatform
        )
        val prevRemoteId = syncedRemoteGame?.id
        syncedRemoteGame = remoteGame
        // If Host switched to a different game, cancel stale auto-download and reset exact sync lock!
        if (!prevRemoteId.isNullOrBlank() && prevRemoteId != gameId) {
            activeDownloadCalls[prevRemoteId]?.cancel()
            activeDownloadCalls.remove(prevRemoteId)
            downloadProgressMap.remove(prevRemoteId)
            downloadBytesMap.remove(prevRemoteId)
            hasExactStateSync = false
            forceNextStateSyncRef.set(true)
            lastAppliedCrcRef.set(-1L)
            lastAppliedStateIdRef.set("")
            lastRemoteP1SeqRef.set(0L)
            lastRemoteP2SeqRef.set(0L)
            mirrorFrameBitmap = null
        }
        val localMatch = downloadedGames.firstOrNull {
            it.id == gameId ||
                (remoteGame.fileName.isNotBlank() && it.fileName.equals(remoteGame.fileName, ignoreCase = true)) ||
                it.title.equals(remoteGame.title, ignoreCase = true)
        }
        if (localMatch != null && localMatch.isDownloaded && File(localMatch.localPath).exists()) {
            if (runningGameId == localMatch.id && isGameRunning) return
            pendingAutoLaunchGameId = null
            startEmbeddedGame(localMatch.copy(platform = Ps1GamesManager.detectGamePlatform(localMatch.fileName, localMatch.fileSize, resolvedPlatform, localMatch.localPath)), fromRemoteSync = true)
        } else {
            selectedGame = remoteGame
            pendingAutoLaunchGameId = remoteGame.id
            downloadProgressMap[remoteGame.id] = downloadProgressMap[remoteGame.id] ?: 0
            downloadBytesMap[remoteGame.id] = downloadBytesMap[remoteGame.id] ?: (0L to remoteGame.fileSize)
            syncStatusLabel = "المضيف يبث «${remoteGame.title}» — جاري التحميل..."
            if (remoteGame.romUrl.isNotBlank()) {
                startDownloadRef[0]?.invoke(remoteGame, true)
            } else {
                Ps1GamesManager.fetchCatalog(context) { _, games, _ ->
                    if (games.isNotEmpty()) {
                        catalogGames.clear()
                        catalogGames.addAll(games)
                    }
                    val resolved = games.firstOrNull {
                        it.id == gameId ||
                            (remoteGame.fileName.isNotBlank() && it.fileName.equals(remoteGame.fileName, ignoreCase = true)) ||
                            it.title.equals(remoteGame.title, ignoreCase = true)
                    }
                    if (resolved != null && resolved.romUrl.isNotBlank() && pendingAutoLaunchGameId == remoteGame.id) {
                        selectedGame = resolved
                        syncedRemoteGame = resolved
                        startDownloadRef[0]?.invoke(resolved, true)
                    }
                }
            }
        }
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
                    val myRole = roomUsers.find { it.id.equals(currentUserId, ignoreCase = true) }?.role ?: if (isHostRef.get()) "مضيف الغرفة 👑" else "لاعب"
                    val curLevel = if (isIntercomTalking) ((micSensitivity - 0.3f) / 1.2f).coerceIn(0.45f, 1.0f) else 0.15f
                    client.broadcastMemberHello(role = myRole, hasCameraActive = isCameraActive, isFrontCamera = isFrontCamera, isTalking = isIntercomTalking, voiceLevel = curLevel, avatarUrl = currentUserAvatar, canChangeVideo = hasPlaybackPermission)
                    client.broadcastRoomPrivacyState(AppSettingsManager.isRoomScreenshotBlock(context))
                    if (isHostRef.get()) {
                        client.broadcastCameraLayout(cameraLayoutMode.name, cameraBoxSize.name, cameraBoxShape.name)
                        client.broadcastNetplaySlots(p1UserId, p1UserName, p2UserId, p2UserName)
                        val activeG = selectedGame
                        if (isGameRunning && activeG != null) {
                            client.broadcastNetplayGame(
                                gameId = activeG.id,
                                title = activeG.title,
                                platform = activeG.platform,
                                romUrl = activeG.romUrl,
                                coverUrl = activeG.coverUrl,
                                fileName = activeG.fileName,
                                fileSize = activeG.fileSize,
                                category = activeG.category,
                                isRunning = true,
                                isPaused = isGamePausedRef.get(),
                                hostId = roomHostId.ifBlank { currentUserId }
                            )
                        }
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
            },
            onNetplayGameReceived = { gId, title, plat, rUrl, cUrl, fName, fSize, cat, running, paused, hId, _ ->
                handleRemoteGameBroadcast(gId, title, plat, rUrl, cUrl, fName, fSize, cat, running, paused, hId)
            },
            onNetplaySlotsReceived = { p1Id, p1Name, p2Id, p2Name ->
                p1UserId = p1Id
                p1UserName = p1Name
                p2UserId = p2Id
                p2UserName = p2Name
                remoteP1MaskRef.set(0)
                remoteP2MaskRef.set(0)
            },
            onNetplayInputReceived = { senderId, slot, mask, _ ->
                // Runs directly on OkHttp reader thread for ultra-low latency
                if (!senderId.equals(currentUserId, ignoreCase = true)) {
                    if (slot == 1) remoteP1MaskRef.set(mask)
                    else if (slot == 2) remoteP2MaskRef.set(mask)
                }
            },
            onNetplayStateSyncReceived = { gId, stateB64, isGzip, fSeq, _ ->
                applyIncomingStateSnapshot(gId, stateB64, isGzip, fSeq)
            },
            onNetplaySlotRequestReceived = { reqId, reqName, slot ->
                if (canControlGameRef.get()) {
                    if (slot == 1) {
                        broadcastCurrentSlots(reqId, reqName, if (p2UserId.equals(reqId, true)) "" else p2UserId, if (p2UserId.equals(reqId, true)) "" else p2UserName)
                    } else if (slot == 2) {
                        broadcastCurrentSlots(if (p1UserId.equals(reqId, true)) "" else p1UserId, if (p1UserId.equals(reqId, true)) "" else p1UserName, reqId, reqName)
                    }
                    Toast.makeText(context, "تم تعيين $reqName كلاعب $slot (P$slot)", Toast.LENGTH_SHORT).show()
                }
            },
            onNetplayResyncRequested = { reqId ->
                if (isHostRef.get() && isGameRunningRef.get()) {
                    // Throttle guest resync bursts so Host core mutex never freezes
                    sendHostStateSnapshot(targetUserId = reqId, force = false)
                }
            },
            isHostHint = isHost,
            onNetplayRestartReceived = { gId, _ ->
                if (!isHostRef.get() && isGameRunning && runningGameId == gId) {
                    forceNextStateSyncRef.set(true)
                    restartEmbeddedGame(fromRemoteSync = true)
                }
            },
            onNetplayHeartbeatReceived = { gId, fSeq, running, paused ->
                if (!isHostRef.get()) {
                    if (fSeq > 0L) {
                        hostFrameRef.set(fSeq)
                        hostFrameReceivedAtMs.set(System.currentTimeMillis())
                    }
                    if (!running && isGameRunningRef.get()) {
                        coroutineScope.launch(Dispatchers.Main) { stopEmbeddedGame(broadcastStop = false) }
                    } else if (running && paused != isGamePausedRef.get()) {
                        isGamePausedRef.set(paused)
                        forceNextStateSyncRef.set(true)
                        coroutineScope.launch(Dispatchers.Main) {
                            isHostGamePaused = paused
                            if (isGameRunning) audioPlayer.setMuted(if (paused) true else isGameMuted)
                        }
                    } else if (running && gId.isNotBlank() && !isGameRunningRef.get() && !activeDownloadCalls.containsKey(gId)) {
                        // Guest missed initial start packet -> ask for authoritative state immediately
                        val nowMs = System.currentTimeMillis()
                        val lastReq = lastAutoResyncMsRef.get()
                        if (nowMs - lastReq >= 3500L && lastAutoResyncMsRef.compareAndSet(lastReq, nowMs)) {
                            syncSocketHolder[0]?.requestNetplayState()
                        }
                    }
                }
            },
            onNetplayFrameMirrorReceived = { gId, jpgB64, fSeq ->
                applyIncomingFrameMirror(gId, jpgB64, fSeq)
            },
            onNetplayNeedMirrorReceived = { _ ->
                if (isHostRef.get()) {
                    needMirrorFramesUntilMs.set(System.currentTimeMillis() + 12_000L)
                }
            },
            onNetplayStateReadyReceived = { gId, stateId, fSeq, crc32Hex, _, _, _ ->
                fetchAndApplyBinaryState(gId, stateId, fSeq, crc32Hex)
            },
            onNetplayInputSeqReceived = { senderId, slot, mask, _, inputSeq ->
                if (!senderId.equals(currentUserId, ignoreCase = true)) {
                    val nowMs = System.currentTimeMillis()
                    if (slot == 1) {
                        val prevSeq = lastRemoteP1SeqRef.get()
                        if (inputSeq <= 0L || inputSeq >= prevSeq || (prevSeq - inputSeq) > 10_000L) {
                            if (inputSeq > 0L) lastRemoteP1SeqRef.set(inputSeq)
                            lastRemoteP1AtMsRef.set(nowMs)
                            if (remoteP1MaskRef.getAndSet(mask) != mask) hasInputSinceSnapshotRef.set(true)
                        }
                    } else if (slot == 2) {
                        val prevSeq = lastRemoteP2SeqRef.get()
                        if (inputSeq <= 0L || inputSeq >= prevSeq || (prevSeq - inputSeq) > 10_000L) {
                            if (inputSeq > 0L) lastRemoteP2SeqRef.set(inputSeq)
                            lastRemoteP2AtMsRef.set(nowMs)
                            if (remoteP2MaskRef.getAndSet(mask) != mask) hasInputSinceSnapshotRef.set(true)
                        }
                    }
                }
            },
            onSyncPongReceived = { rttMs, _ ->
                liveRttMsRef.set(rttMs)
                if (!isHostRef.get() && hasExactStateSync && isGameRunningRef.get()) {
                    coroutineScope.launch(Dispatchers.Main) {
                        if (!isGamePausedRef.get()) {
                            syncStatusLabel = "متزامن لحظياً ✓ • ${rttMs}ms"
                        }
                    }
                }
            }
        )
    }
    syncSocketHolder[0] = syncSocket

    LaunchedEffect(isHost) {
        syncSocket.updateHostHint(isHost)
        if (isHost && isGameRunning && selectedGame != null) {
            val activeG = selectedGame!!
            syncSocket.broadcastNetplaySlots(p1UserId, p1UserName, p2UserId, p2UserName)
            syncSocket.broadcastNetplayGame(
                gameId = activeG.id,
                title = activeG.title,
                platform = activeG.platform,
                romUrl = activeG.romUrl,
                coverUrl = activeG.coverUrl,
                fileName = activeG.fileName,
                fileSize = activeG.fileSize,
                category = activeG.category,
                isRunning = true,
                isPaused = isGamePausedRef.get(),
                hostId = roomHostId.ifBlank { currentUserId }
            )
            sendHostStateSnapshot(force = true)
        }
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

    LaunchedEffect(canControlGameRoom) {
        if (!canControlGameRoom) {
            isDownloadCatalogOpen = false
            gameToDelete = null
            if (activeSubTab == Ps1RoomSubTab.PLATFORM) {
                activeSubTab = Ps1RoomSubTab.CHAT
            }
        }
    }
    LaunchedEffect(activeSubTab, canControlGameRoom) {
        if (activeSubTab == Ps1RoomSubTab.CHAT) unreadChatCount = 0
        if (activeSubTab == Ps1RoomSubTab.PLATFORM && canControlGameRoom) refreshCatalog(showErrorToast = false)
    }
    LaunchedEffect(isDownloadCatalogOpen, canControlGameRoom) {
        if (isDownloadCatalogOpen && canControlGameRoom) refreshCatalog(showErrorToast = false)
        else if (isDownloadCatalogOpen && !canControlGameRoom) isDownloadCatalogOpen = false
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
        // Silently hydrate catalog for all members so Host-broadcast games resolve cover/ROM URL immediately (Store UI stays locked for Guests!)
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
        Ps1GamesManager.fetchRooms(context) { rooms ->
            rooms.firstOrNull { it.roomId.equals(roomId, ignoreCase = true) }?.hostId?.takeIf { it.isNotBlank() }?.let {
                roomHostId = it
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
            isGameRunning = false
            isFullscreenPlay = false
            runningGameId = null
            panelTouchMask = 0
            gamepadManager.updateTouchMask(0)
            Thread {
                runCatching { audioPlayer.stop() }
                runCatching { coreManager.unload() }
            }.start()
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

    fun startDownloadingGame(game: Ps1GameItem, autoLaunchOnFinish: Boolean = false) {
        if (activeDownloadCalls.containsKey(game.id)) return
        downloadErrorMap.remove(game.id)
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
                if (ok && updated != null) {
                    downloadAutoRetrySet.remove(game.id)
                    downloadErrorMap.remove(game.id)
                    downloadProgressMap.remove(game.id)
                    downloadBytesMap.remove(game.id)
                    Toast.makeText(context, "تم تحميل «${updated.title}» بنجاح", Toast.LENGTH_SHORT).show()
                    reloadDownloaded()
                    selectedGame = updated
                    val idx = catalogGames.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) catalogGames[idx] = updated
                    val isStillCurrentRemoteTarget = syncedRemoteGame == null || syncedRemoteGame?.id == updated.id
                    if ((autoLaunchOnFinish && isStillCurrentRemoteTarget) || pendingAutoLaunchGameId == updated.id || syncedRemoteGame?.id == updated.id) {
                        pendingAutoLaunchGameId = null
                        startEmbeddedGame(updated, fromRemoteSync = true)
                    }
                } else if (!err.isNullOrBlank()) {
                    val alreadyRetried = downloadAutoRetrySet[game.id] == true
                    val isCancel = err.contains("إلغاء")
                    if (!isCancel && !alreadyRetried) {
                        downloadAutoRetrySet[game.id] = true
                        Ps1GamesManager.fetchCatalog(context) { catOk, freshList, _ ->
                            if (freshList.isNotEmpty()) {
                                catalogGames.clear()
                                catalogGames.addAll(freshList)
                            }
                            fun normKey(raw: String): String =
                                Ps1GamesManager.cleanDisplayTitle(raw)
                                    .substringBeforeLast('.')
                                    .lowercase()
                                    .replace(Regex("[^a-z0-9\\u0600-\\u06ff]+"), "")
                            val targetFn = game.fileName.trim().lowercase()
                            val targetStem = normKey(game.fileName.ifBlank { game.title })
                            val targetTitleStem = normKey(game.title)
                            val failedUrl = game.romUrl.trim()
                            val candidates = if (catOk || freshList.isNotEmpty()) {
                                freshList.filter { it.romUrl.isNotBlank() }
                            } else emptyList()
                            val freshGame =
                                candidates.firstOrNull { !it.romUrl.trim().equals(failedUrl, ignoreCase = true) && targetFn.isNotBlank() && it.fileName.trim().lowercase() == targetFn }
                                    ?: candidates.firstOrNull { !it.romUrl.trim().equals(failedUrl, ignoreCase = true) && targetStem.length >= 6 && normKey(it.fileName) == targetStem }
                                    ?: candidates.firstOrNull { !it.romUrl.trim().equals(failedUrl, ignoreCase = true) && targetTitleStem.length >= 6 && normKey(it.title) == targetTitleStem }
                                    ?: candidates.firstOrNull { !it.romUrl.trim().equals(failedUrl, ignoreCase = true) && it.id == game.id }
                                    ?: candidates.firstOrNull { it.id == game.id }
                            if (freshGame != null && freshGame.romUrl.isNotBlank()) {
                                if (freshGame.id != game.id) {
                                    downloadProgressMap.remove(game.id)
                                    downloadBytesMap.remove(game.id)
                                    downloadAutoRetrySet.remove(game.id)
                                    downloadAutoRetrySet[freshGame.id] = true
                                }
                                selectedGame = freshGame
                                if (syncedRemoteGame?.id == game.id) syncedRemoteGame = freshGame
                                if (pendingAutoLaunchGameId == game.id) pendingAutoLaunchGameId = freshGame.id
                                startDownloadingGame(freshGame, autoLaunchOnFinish)
                            } else {
                                downloadProgressMap.remove(game.id)
                                downloadBytesMap.remove(game.id)
                                downloadErrorMap[game.id] = err
                                if (pendingAutoLaunchGameId == game.id) pendingAutoLaunchGameId = null
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        }
                    } else {
                        downloadAutoRetrySet.remove(game.id)
                        downloadProgressMap.remove(game.id)
                        downloadBytesMap.remove(game.id)
                        downloadErrorMap[game.id] = err
                        if (pendingAutoLaunchGameId == game.id) pendingAutoLaunchGameId = null
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                } else {
                    downloadProgressMap.remove(game.id)
                    downloadBytesMap.remove(game.id)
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
    startDownloadRef[0] = { g, autoLaunch -> startDownloadingGame(g, autoLaunch) }

    BackHandler {
        when {
            isFullscreenPlay -> isFullscreenPlay = false
            isDownloadCatalogOpen -> isDownloadCatalogOpen = false
            selectedUserId != null -> selectedUserId = null
            isExitConfirmDialogOpen -> isExitConfirmDialogOpen = false
            activeSubTab != (if (canControlGameRoom) Ps1RoomSubTab.PLATFORM else Ps1RoomSubTab.CHAT) ->
                activeSubTab = if (canControlGameRoom) Ps1RoomSubTab.PLATFORM else Ps1RoomSubTab.CHAT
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

                // 2. CLEAN TOP GAME DISPLAY STAGE — ZERO BUTTONS OR TOUCH OVERLAYS ON VIDEO SCREEN
                val stageDownloadPct = selectedGame?.let { downloadProgressMap[it.id] }
                val stageDownloadBytes = selectedGame?.let { downloadBytesMap[it.id] }
                val stageDownloadErr = selectedGame?.let { downloadErrorMap[it.id] }.orEmpty()
                Ps1EmbeddedStageBox(
                    selectedGame = selectedGame,
                    isGameRunning = isGameRunning,
                    isEmulatorLoading = isEmulatorLoading,
                    loadingStatusText = loadingStatusText,
                    isFullscreenPlay = isFullscreenPlay,
                    emulatorErrorText = emulatorErrorText,
                    downloadProgressPct = stageDownloadPct,
                    downloadBytes = stageDownloadBytes,
                    isRemoteHostBroadcast = !isHost && syncedRemoteGame?.id == selectedGame?.id,
                    canControlGameRoom = canControlGameRoom,
                    isHost = isHost,
                    mirrorFrameBitmap = if (!isHost && (!isGameRunning || !hasExactStateSync)) mirrorFrameBitmap else null,
                    isHostGamePaused = isHostGamePaused,
                    onHostSurfaceReady = { sv -> hostSurfaceRef[0] = WeakReference(sv) },
                    height = playerHeight,
                    isDark = isDark,
                    onDismissError = {
                        emulatorErrorText = ""
                        selectedGame?.let { downloadErrorMap.remove(it.id) }
                        coreManager.clearLastPs2CrashTrace()
                    },
                    onLaunchExternalPs2 = { localPath ->
                        launchExternalPs2Emulator(context, localPath)
                    },
                    downloadErrorText = stageDownloadErr,
                    onRetryDownload = {
                        val g = selectedGame ?: syncedRemoteGame
                        if (g != null) {
                            downloadAutoRetrySet.remove(g.id)
                            downloadErrorMap.remove(g.id)
                            startDownloadingGame(g, autoLaunchOnFinish = !isHost || syncedRemoteGame?.id == g.id)
                        }
                    },
                    onPlayClick = {
                        if (!canControlGameRoom) {
                            Toast.makeText(context, "تشغيل اللعبة متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
                            return@Ps1EmbeddedStageBox
                        }
                        val game = selectedGame
                        if (game != null && game.isDownloaded) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            startEmbeddedGame(game)
                        } else if (canControlGameRoom) {
                            refreshCatalog(showErrorToast = false)
                            isDownloadCatalogOpen = true
                        }
                    },
                    onOpenStoreClick = {
                        if (!canControlGameRoom) {
                            Toast.makeText(context, "متجر الألعاب مقفول للضيف — متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
                            return@Ps1EmbeddedStageBox
                        }
                        refreshCatalog(showErrorToast = false)
                        isDownloadCatalogOpen = true
                    }
                )

                // Sleek external bar BELOW screen when a game is running (keeps game display 100% clean)
                if (isGameRunning && !isCompactChatTyping) {
                    Spacer(modifier = Modifier.height(5.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { isFullscreenPlay = !isFullscreenPlay },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isDark) DarkSurface else Color.White,
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                            modifier = Modifier.weight(1f).height(30.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("ملء الشاشة", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), maxLines = 1)
                            }
                        }
                        Surface(
                            onClick = { isGameMuted = !isGameMuted },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isDark) DarkSurface else Color.White,
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                            modifier = Modifier.weight(0.8f).height(30.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Icon(if (isGameMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, contentDescription = null, tint = if (isGameMuted) Color(0xFFDC2626) else Color(0xFF2563EB), modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(if (isGameMuted) "صامت" else "صوت", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), maxLines = 1)
                            }
                        }
                        SharedDisplayEnhancementIconButton(isDark = isDark)
                        if (canControlGameRoom) {
                            Surface(
                                onClick = { togglePauseEmbeddedGame() },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isHostGamePaused) Color(0xFF16A34A).copy(alpha = 0.14f) else (if (isDark) DarkSurface else Color.White),
                                border = BorderStroke(1.dp, if (isHostGamePaused) Color(0xFF16A34A).copy(alpha = 0.45f) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))),
                                modifier = Modifier.weight(0.9f).height(30.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                    Icon(
                                        imageVector = if (isHostGamePaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = null,
                                        tint = if (isHostGamePaused) Color(0xFF16A34A) else Color(0xFF2563EB),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text(if (isHostGamePaused) "استئناف" else "مؤقت", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isHostGamePaused) Color(0xFF16A34A) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)), maxLines = 1)
                                }
                            }
                            Surface(
                                onClick = { restartEmbeddedGame(fromRemoteSync = false) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFD97706).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFD97706).copy(alpha = 0.4f)),
                                modifier = Modifier.weight(0.85f).height(30.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                    Icon(Icons.Default.RestartAlt, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("إعادة", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFFD97706), maxLines = 1)
                                }
                            }
                            Surface(
                                onClick = { stopEmbeddedGame(broadcastStop = true) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFDC2626).copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.4f)),
                                modifier = Modifier.weight(0.85f).height(30.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                    Icon(Icons.Default.Stop, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("إيقاف", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFFDC2626), maxLines = 1)
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9),
                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                                modifier = Modifier.weight(1.3f).height(30.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(if (hasExactStateSync) "متزامن مع المضيف" else "التحكم للمضيف", fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF64748B), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (isNdsGameActive) {
                        Spacer(modifier = Modifier.height(5.dp))
                        NdsQuickToolsBar(
                            layoutMode = ndsLayoutMode,
                            micBlowing = ndsMicBlowing,
                            lidClosed = ndsLidClosed,
                            isDark = isDark,
                            compact = false,
                            onCycleLayout = {
                                ndsLayoutMode = NdsScreenLayout.fromCode(ndsLayoutMode).next().code
                            },
                            onSwapScreens = {
                                ndsLayoutMode = NdsScreenLayout.fromCode(ndsLayoutMode).swap().code
                            },
                            onMicBlowChange = { ndsMicBlowing = it },
                            onToggleLid = { ndsLidClosed = !ndsLidClosed }
                        )
                    }
                }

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
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(modifier = if (canControlGameRoom) Modifier else Modifier.alpha(0.45f)) {
                                        YouTubeDockIconButton(
                                            icon = if (canControlGameRoom) Icons.Default.SportsEsports else Icons.Default.Lock,
                                            label = "الألعاب",
                                            isActive = canControlGameRoom && activeSubTab == Ps1RoomSubTab.PLATFORM,
                                            badgeCount = if (canControlGameRoom && downloadedGames.isNotEmpty()) downloadedGames.size else null,
                                            isDark = isDark
                                        ) {
                                            if (canControlGameRoom) {
                                                activeSubTab = Ps1RoomSubTab.PLATFORM
                                            } else {
                                                Toast.makeText(context, "قسم الألعاب ومتجر الألعاب مقفول للضيف — متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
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
                                canControlGameRoom = canControlGameRoom,
                                isDark = isDark,
                                onOpenGameStore = {
                                    refreshCatalog(showErrorToast = false)
                                    isDownloadCatalogOpen = true
                                },
                                onSelectGame = { selectedGame = it },
                                onPlayGame = { game ->
                                    if (!canControlGameRoom) {
                                        Toast.makeText(context, "تشغيل أو تغيير اللعبة متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
                                        return@Ps1PlatformTabContent
                                    }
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
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Ps1PlayerSlotsCard(
                                    roomUsers = roomUsers,
                                    currentUserId = currentUserId,
                                    isHost = canControlGameRoom,
                                    isStealthMode = isStealthMode,
                                    p1UserId = p1UserId,
                                    p1UserName = p1UserName,
                                    p2UserId = p2UserId,
                                    p2UserName = p2UserName,
                                    isDark = isDark,
                                    onAssignSlot = { user, slot ->
                                        if (canControlGameRoom) {
                                            when (slot) {
                                                1 -> {
                                                    val newP2Id = if (p2UserId.equals(user.id, true)) "" else p2UserId
                                                    val newP2Name = if (p2UserId.equals(user.id, true)) "" else p2UserName
                                                    broadcastCurrentSlots(user.id, user.name, newP2Id, newP2Name)
                                                }
                                                2 -> {
                                                    val newP1Id = if (p1UserId.equals(user.id, true)) "" else p1UserId
                                                    val newP1Name = if (p1UserId.equals(user.id, true)) "" else p1UserName
                                                    broadcastCurrentSlots(newP1Id, newP1Name, user.id, user.name)
                                                }
                                            }
                                            Toast.makeText(context, "تم تعيين ${user.name} كلاعب $slot (P$slot)", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onClearSlot = { slot ->
                                        if (canControlGameRoom) {
                                            if (slot == 1) broadcastCurrentSlots("", "", p2UserId, p2UserName)
                                            else broadcastCurrentSlots(p1UserId, p1UserName, "", "")
                                        }
                                    },
                                    onRequestSlot = { slot ->
                                        if (!canControlGameRoom && !isStealthMode) {
                                            syncSocket.requestNetplaySlot(slot)
                                            Toast.makeText(context, "تم إرسال طلب اختيار اللاعب $slot (P$slot)", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            }
                        }

                        Ps1RoomSubTab.GAMEPAD -> {
                            val activePlatformName = selectedGame?.let { g ->
                                emulatorsList.firstOrNull { it.id.equals(g.platform, true) }?.shortName
                                    ?: g.platform.uppercase()
                            } ?: controllerStyle.shortAr
                            Ps1GamepadSettingsPanel(
                                isDark = isDark,
                                isGameRunning = isGameRunning,
                                selectedGameTitle = selectedGame?.title,
                                activePlatformLabel = activePlatformName,
                                myPlayerSlot = myPlayerSlot,
                                isHost = isHost,
                                p1Name = p1UserName,
                                p2Name = p2UserName,
                                syncStatusLabel = syncStatusLabel,
                                controllerStyle = controllerStyle,
                                movementMode = movementMode,
                                videoQualityMode = videoQualityMode,
                                showTouchControls = showTouchControls,
                                dpadScale = dpadScale,
                                actionScale = actionScale,
                                controlsAlpha = controlsAlpha,
                                hapticEnabled = hapticEnabled,
                                onControllerStyleChange = {
                                    controllerStyle = it
                                    GameControlPrefs.setControllerStyle(context, it)
                                },
                                onMovementModeChange = {
                                    movementMode = it
                                    GameControlPrefs.setMovementMode(context, it)
                                },
                                onVideoQualityChange = {
                                    videoQualityMode = it
                                    GameControlPrefs.setVideoQuality(context, it)
                                    NativeCoreBridge.safeSetVideoQuality(it)
                                },
                                onVirtualPadMaskChange = { panelTouchMask = it },
                                onToggleTouchControls = {
                                    showTouchControls = it
                                    GameControlPrefs.setShowTouch(context, it)
                                },
                                onDpadScaleChange = {
                                    dpadScale = it
                                    GameControlPrefs.setDpadScale(context, it)
                                },
                                onActionScaleChange = {
                                    actionScale = it
                                    GameControlPrefs.setActionScale(context, it)
                                },
                                onControlsAlphaChange = {
                                    controlsAlpha = it
                                    GameControlPrefs.setControlsAlpha(context, it)
                                },
                                onHapticChange = {
                                    hapticEnabled = it
                                    GameControlPrefs.setHaptic(context, it)
                                },
                                onResyncNow = {
                                    if (canControlGameRoom && isGameRunning) {
                                        sendHostStateSnapshot(force = true)
                                        Toast.makeText(context, "تم إرسال لقطة مزامنة لجميع الضيوف", Toast.LENGTH_SHORT).show()
                                    } else if (!canControlGameRoom && isGameRunning) {
                                        syncSocket.requestNetplayResync()
                                        Toast.makeText(context, "تم طلب مزامنة فورية من المضيف", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onResetDefaults = {
                                    dpadScale = 1.0f
                                    actionScale = 1.0f
                                    controlsAlpha = 0.78f
                                    hapticEnabled = true
                                    showTouchControls = true
                                    videoQualityMode = VideoQualityMode.HD_SHARP.code
                                    GameControlPrefs.setDpadScale(context, 1.0f)
                                    GameControlPrefs.setActionScale(context, 1.0f)
                                    GameControlPrefs.setControlsAlpha(context, 0.78f)
                                    GameControlPrefs.setHaptic(context, true)
                                    GameControlPrefs.setShowTouch(context, true)
                                    GameControlPrefs.setVideoQuality(context, VideoQualityMode.HD_SHARP.code)
                                    NativeCoreBridge.safeSetVideoQuality(VideoQualityMode.HD_SHARP.code)
                                },
                                onFullscreenToggle = {
                                    if (isGameRunning) {
                                        isFullscreenPlay = true
                                    } else if (canControlGameRoom) {
                                        val game = selectedGame
                                        if (game != null && game.isDownloaded) {
                                            startEmbeddedGame(game)
                                            isFullscreenPlay = true
                                        } else {
                                            Toast.makeText(context, "اختر لعبة من «الألعاب» لتشغيلها أولاً", Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "بانتظار المضيف أو المشرف لتشغيل اللعبة", Toast.LENGTH_SHORT).show()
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

                                        HorizontalDivider(color = if (isDark) DarkBorder else Color(0xFFE2EAFD))

                                        VideoQualitySelectorSection(
                                            selectedQualityCode = videoQualityMode,
                                            isDark = isDark,
                                            onSelectQuality = {
                                                videoQualityMode = it
                                                GameControlPrefs.setVideoQuality(context, it)
                                                NativeCoreBridge.safeSetVideoQuality(it)
                                            }
                                        )

                                        HorizontalDivider(color = if (isDark) DarkBorder else Color(0xFFE2EAFD))

                                        PspAdvancedSettingsSection(
                                            pspResScale = pspResScale,
                                            pspFrameSkip = pspFrameSkip,
                                            pspAniso = pspAniso,
                                            pspTexScale = pspTexScale,
                                            gameSpeedPercent = gameSpeedPercent,
                                            isDark = isDark,
                                            onPspResScaleChange = { pspResScale = it },
                                            onPspFrameSkipChange = { pspFrameSkip = it },
                                            onPspAnisoChange = { pspAniso = it },
                                            onPspTexScaleChange = { pspTexScale = it },
                                            onGameSpeedPercentChange = { gameSpeedPercent = it },
                                            onResetDefaults = {
                                                pspResScale = 2
                                                pspFrameSkip = 0
                                                pspAniso = 4
                                                pspTexScale = 1
                                                gameSpeedPercent = 100
                                                Toast.makeText(context, "تمت استعادة إعدادات PSP الافتراضية ✅", Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        HorizontalDivider(color = if (isDark) DarkBorder else Color(0xFFE2EAFD))

                                        NdsAdvancedSettingsSection(
                                            ndsLayoutMode = ndsLayoutMode,
                                            ndsScreenGap = ndsScreenGap,
                                            ndsConsoleMode = ndsConsoleMode,
                                            hasExternalBios = remember(isGameRunning, selectedGame?.id) { coreManager.hasNdsBios(context) },
                                            hasDsiBios = remember(isGameRunning, selectedGame?.id) { coreManager.hasDsiBios(context) },
                                            isDark = isDark,
                                            onLayoutModeChange = { ndsLayoutMode = it },
                                            onScreenGapChange = { ndsScreenGap = it },
                                            onConsoleModeChange = { ndsConsoleMode = it },
                                            onResetDefaults = {
                                                ndsLayoutMode = 0
                                                ndsScreenGap = 0
                                                ndsConsoleMode = 0
                                                ndsMicBlowing = false
                                                ndsLidClosed = false
                                                Toast.makeText(context, "تمت استعادة إعدادات Nintendo DS الافتراضية ✅", Toast.LENGTH_SHORT).show()
                                            }
                                        )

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

    // Fullscreen Edge-to-Edge Game Display (unified rotated shell + 5s auto-hide bar + physical-left HUD + persistent gamepad)
    if (isFullscreenPlay && isGameRunning) {
        val exitGameFullscreen = {
            fullscreenTouchButtons.clear()
            fullscreenDirectionMask = 0
            panelTouchMask = 0
            isFullscreenPlay = false
        }
        SharedFullscreenLandscapeShell(
            roomUsers = roomUsers,
            chatMessages = chatMessages,
            currentUserId = currentUserId,
            roomTitle = roomTitle,
            isLocalTalking = isIntercomTalking,
            isLocalCameraActive = isCameraActive,
            isFillScreen = isFullscreenFillScreen,
            onToggleFillScreen = {
                val next = !isFullscreenFillScreen
                isFullscreenFillScreen = next
                FullscreenHudPrefs.setFillScreen(context, next)
                NativeCoreBridge.safeSetFillScreenMode(next)
            },
            onExitFullscreen = exitGameFullscreen,
            interceptMediaTaps = false,
            mediaContent = {
                val mirrorSnap = if (!isHost && !hasExactStateSync) mirrorFrameBitmap else null
                if (mirrorSnap != null) {
                    Image(
                        bitmap = mirrorSnap,
                        contentDescription = null,
                        contentScale = if (isFullscreenFillScreen) ContentScale.FillBounds else ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AndroidView(
                        factory = { ctx ->
                            GameSurfaceView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                isTouchPointerEnabled = isNdsGameActive
                            }
                        },
                        update = { sv ->
                            sv.isTouchPointerEnabled = isNdsGameActive
                            if (runCatching { sv.holder?.surface?.isValid == true }.getOrDefault(false)) {
                                NativeCoreBridge.safeSetSurface(sv.holder.surface)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            topBarExtraContent = { onInteract ->
                if (showTouchControls) {
                    ControllerQuickSwitcherBar(
                        selectedStyle = controllerStyle,
                        movementMode = movementMode,
                        isDark = true,
                        compact = true,
                        onSelectStyle = {
                            onInteract()
                            controllerStyle = it
                            GameControlPrefs.setControllerStyle(context, it)
                        },
                        onMovementModeChange = {
                            onInteract()
                            movementMode = it
                            GameControlPrefs.setMovementMode(context, it)
                        },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (isNdsGameActive) {
                    NdsQuickToolsBar(
                        layoutMode = ndsLayoutMode,
                        micBlowing = ndsMicBlowing,
                        lidClosed = ndsLidClosed,
                        isDark = true,
                        compact = true,
                        onCycleLayout = {
                            onInteract()
                            ndsLayoutMode = NdsScreenLayout.fromCode(ndsLayoutMode).next().code
                        },
                        onSwapScreens = {
                            onInteract()
                            ndsLayoutMode = NdsScreenLayout.fromCode(ndsLayoutMode).swap().code
                        },
                        onMicBlowChange = {
                            onInteract()
                            ndsMicBlowing = it
                        },
                        onToggleLid = {
                            onInteract()
                            ndsLidClosed = !ndsLidClosed
                        },
                        modifier = Modifier.weight(1f, fill = false).widthIn(max = 260.dp)
                    )
                }
                if (showTouchControls) {
                    FullscreenIconChip(
                        icon = Icons.Default.OpenWith,
                        contentDescription = "ترتيب وتحريك أزرار التحكم",
                        active = isEditingGamepadLayout,
                        activeColor = Color(0xFF10B981),
                        onClick = {
                            onInteract()
                            isEditingGamepadLayout = !isEditingGamepadLayout
                        }
                    )
                }
                FullscreenIconChip(
                    icon = Icons.Default.Gamepad,
                    contentDescription = "أزرار التحكم",
                    active = showTouchControls,
                    activeColor = controllerStyle.accentColor,
                    onClick = {
                        onInteract()
                        val next = !showTouchControls
                        showTouchControls = next
                        GameControlPrefs.setShowTouch(context, next)
                        if (!next) {
                            isEditingGamepadLayout = false
                            fullscreenTouchButtons.clear()
                            fullscreenDirectionMask = 0
                            panelTouchMask = 0
                        }
                    }
                )
            },
            persistentOverlay = {
                if (showTouchControls) {
                    MultiConsoleControllerDeck(
                        style = controllerStyle,
                        movementMode = movementMode,
                        pressedBits = fullscreenTouchButtons,
                        directionMask = fullscreenDirectionMask,
                        isGameRunning = true,
                        dpadScale = dpadScale,
                        actionScale = actionScale,
                        controlsAlpha = controlsAlpha,
                        transparentOverlay = true,
                        isEditingLayout = isEditingGamepadLayout,
                        layoutRevision = gamepadLayoutRev,
                        onFinishEditing = { isEditingGamepadLayout = false },
                        onResetLayout = { gamepadLayoutRev++ },
                        onSetBit = { bit, pressed ->
                            if (fullscreenTouchButtons[bit] != pressed) {
                                fullscreenTouchButtons[bit] = pressed
                                panelTouchMask = mergePadMask(fullscreenTouchButtons, fullscreenDirectionMask)
                                if (pressed && hapticEnabled) {
                                    runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                }
                            }
                        },
                        onDirectionMaskChange = { newDir ->
                            if (fullscreenDirectionMask != newDir) {
                                fullscreenDirectionMask = newDir
                                panelTouchMask = mergePadMask(fullscreenTouchButtons, newDir)
                                if (newDir != 0 && hapticEnabled) {
                                    runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                }
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            },
            mediaVolume = gameVolume,
            isMediaMuted = isGameMuted,
            onMediaVolumeChange = { vol ->
                gameVolume = vol.coerceIn(0f, 1f)
                if (isGameMuted && vol > 0.01f) isGameMuted = false
            },
            onToggleMediaMute = { isGameMuted = !isGameMuted },
            onToggleMic = { setTalking(!isIntercomTalking) },
            onToggleCamera = { toggleCamera() },
            onSendMessage = { msg ->
                val clean = msg.trim()
                if (clean.isNotEmpty()) {
                    chatMessages.add(YouTubeChatMessage("pc_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(5)}", currentUserName, clean, "الآن", true))
                    syncSocket.broadcastChatMessage(clean)
                }
            },
            canSeek = false,
            onSwitchCamera = {
                isFrontCamera = !isFrontCamera
                if (isCameraActive) ZegoCallManager.switchWatchPartyCamera(isFrontCamera)
                syncSocket.broadcastCameraState(isCameraActive, isFrontCamera)
            },
            canManageMembers = (isHost || isAppOwner) && !isStealthMode,
            onMemberAction = { target, action ->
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
            gamesPanelContent = { onInteract ->
                // Live summary badge
                val curMode = VideoQualityMode.fromCode(videoQualityMode)
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = Color(0xFF4C1D95).copy(alpha = 0.45f),
                    border = BorderStroke(0.7.dp, Color(0xFFA78BFA).copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${curMode.shortAr} • PSP ${pspResScale}x • FS $pspFrameSkip • ${gameSpeedPercent}%",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFDDD6FE),
                            fontFamily = TajawalFontFamily,
                            maxLines = 1
                        )
                        Text(
                            text = "أعضاء: ${roomUsers.size}",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF93C5FD),
                            fontFamily = TajawalFontFamily
                        )
                    }
                }

                // Independent Gamepad Group Positioning toggle (works in BOTH Portrait & Landscape!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Surface(
                        onClick = {
                            onInteract()
                            if (!showTouchControls) {
                                showTouchControls = true
                                GameControlPrefs.setShowTouch(context, true)
                            }
                            isEditingGamepadLayout = !isEditingGamepadLayout
                        },
                        shape = RoundedCornerShape(9.dp),
                        color = if (isEditingGamepadLayout) Color(0xFF10B981) else Color(0xFF1D4ED8).copy(alpha = 0.65f),
                        border = BorderStroke(0.7.dp, if (isEditingGamepadLayout) Color(0xFF6EE7B7) else Color(0xFF60A5FA).copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).height(29.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.OpenWith, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isEditingGamepadLayout) "إنهاء ترتيب الأزرار" else "تحريك وترتيب الأزرار",
                                fontSize = 8.8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = TajawalFontFamily,
                                maxLines = 1
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            onInteract()
                            GameControlPrefs.resetAllGroupOffsets(context, isPortrait = false)
                            GameControlPrefs.resetAllGroupOffsets(context, isPortrait = true)
                            gamepadLayoutRev++
                            Toast.makeText(context, "تمت إعادة أماكن الأزرار للوضع الافتراضي", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(9.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier.height(29.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                            Text(
                                text = "إعادة ضبط",
                                fontSize = 8.6.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFDE68A),
                                fontFamily = TajawalFontFamily
                            )
                        }
                    }
                }

                // Player Assignment (P1 / P2)
                Text(
                    text = "تحديد اللاعبين (P1 / P2)",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.92f),
                    fontFamily = TajawalFontFamily
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    listOf(
                        Triple(1, p1UserName.ifBlank { "شاغر" }, p1UserId),
                        Triple(2, p2UserName.ifBlank { "شاغر" }, p2UserId)
                    ).forEach { (slot, label, holderId) ->
                        val isFilled = holderId.isNotBlank()
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = if (isFilled) Color(0xFF1D4ED8).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(0.7.dp, if (isFilled) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "P$slot: $label",
                                    fontSize = 8.8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontFamily = TajawalFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (canControlGameRoom && isFilled) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "إفراغ P$slot",
                                        tint = Color(0xFFFCA5A5),
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clickable {
                                                onInteract()
                                                if (slot == 1) broadcastCurrentSlots("", "", p2UserId, p2UserName)
                                                else broadcastCurrentSlots(p1UserId, p1UserName, "", "")
                                            }
                                    )
                                } else if (!canControlGameRoom && !isStealthMode && !isFilled) {
                                    Text(
                                        text = "طلب",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF93C5FD),
                                        fontFamily = TajawalFontFamily,
                                        modifier = Modifier.clickable {
                                            onInteract()
                                            syncSocket.requestNetplaySlot(slot)
                                            Toast.makeText(context, "تم إرسال طلب اللاعب $slot", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                if (canControlGameRoom && roomUsers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        roomUsers.forEach { member ->
                            val isP1 = p1UserId.equals(member.id, true)
                            val isP2 = p2UserId.equals(member.id, true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = member.name.ifBlank { "لاعب" },
                                    fontSize = 8.8.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    fontFamily = TajawalFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    onClick = {
                                        onInteract()
                                        val nextP2Id = if (p2UserId.equals(member.id, true)) "" else p2UserId
                                        val nextP2Name = if (p2UserId.equals(member.id, true)) "" else p2UserName
                                        broadcastCurrentSlots(member.id, member.name, nextP2Id, nextP2Name)
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isP1) Color(0xFF2563EB) else Color.White.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "P1",
                                        fontSize = 7.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                                Surface(
                                    onClick = {
                                        onInteract()
                                        val nextP1Id = if (p1UserId.equals(member.id, true)) "" else p1UserId
                                        val nextP1Name = if (p1UserId.equals(member.id, true)) "" else p1UserName
                                        broadcastCurrentSlots(nextP1Id, nextP1Name, member.id, member.name)
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isP2) Color(0xFF059669) else Color.White.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "P2",
                                        fontSize = 7.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Smart HD Processing / Resolution
                Text(
                    text = "معالجة الصورة والدقة (HD)",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.92f),
                    fontFamily = TajawalFontFamily
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VideoQualityMode.entries.forEach { mode ->
                        val sel = videoQualityMode == mode.code
                        Surface(
                            onClick = {
                                onInteract()
                                videoQualityMode = mode.code
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) Color(0xFF7C3AED) else Color.White.copy(alpha = 0.10f),
                            border = BorderStroke(0.7.dp, if (sel) Color(0xFFC4B5FD) else Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier.weight(1f).height(25.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = mode.shortAr,
                                    fontSize = 8.4.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    color = Color.White,
                                    fontFamily = TajawalFontFamily,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // PSP Resolution Scale & Frame Skip (FPS)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "دقة PSP",
                            fontSize = 8.8.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.85f),
                            fontFamily = TajawalFontFamily
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            listOf(1, 2, 3).forEach { scale ->
                                val sel = pspResScale == scale
                                Surface(
                                    onClick = {
                                        onInteract()
                                        pspResScale = scale
                                    },
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (sel) Color(0xFF2563EB) else Color.White.copy(alpha = 0.10f),
                                    modifier = Modifier.weight(1f).height(24.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("${scale}x", fontSize = 8.2.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "تخطي الفريمات (FS)",
                            fontSize = 8.8.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.85f),
                            fontFamily = TajawalFontFamily
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            listOf(0, 1, 2, 3).forEach { fs ->
                                val sel = pspFrameSkip == fs
                                Surface(
                                    onClick = {
                                        onInteract()
                                        pspFrameSkip = fs
                                    },
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (sel) Color(0xFF059669) else Color.White.copy(alpha = 0.10f),
                                    modifier = Modifier.weight(1f).height(24.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("$fs", fontSize = 8.2.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }

                // Game Speed Control (60%–100%)
                Text(
                    text = "سرعة اللعبة: ${gameSpeedPercent}%",
                    fontSize = 8.8.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.85f),
                    fontFamily = TajawalFontFamily
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    listOf(60, 75, 85, 90, 100).forEach { pct ->
                        val sel = gameSpeedPercent == pct
                        Surface(
                            onClick = {
                                onInteract()
                                gameSpeedPercent = pct
                            },
                            shape = RoundedCornerShape(7.dp),
                            color = if (sel) Color(0xFFD97706) else Color.White.copy(alpha = 0.10f),
                            modifier = Modifier.weight(1f).height(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("${pct}%", fontSize = 7.8.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            }
                        }
                    }
                }
            }
        )
    }

    // NEARLY FULL-SCREEN GAME STORE OVERLAY (Host / Moderator only — strictly locked for Guests)
    if (isDownloadCatalogOpen && canControlGameRoom) {
        Ps1CatalogOverlayDialog(
            games = catalogGames.toList(),
            emulators = emulatorsList.toList(),
            isLoading = isCatalogLoading,
            errorText = catalogError,
            downloadProgressMap = downloadProgressMap,
            downloadBytesMap = downloadBytesMap,
            activeIds = activeDownloadCalls.keys.toSet(),
            canControlGameRoom = canControlGameRoom,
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
                if (!canControlGameRoom) {
                    Toast.makeText(context, "تشغيل اللعبة متاح للمضيف والمشرفين فقط", Toast.LENGTH_SHORT).show()
                    return@Ps1CatalogOverlayDialog
                }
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
                    if (runningGameId == target.id) stopEmbeddedGame(broadcastStop = canControlGameRoom)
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

private fun launchExternalPs2Emulator(context: Context, localPath: String): Boolean {
    val candidates = listOf("xyz.aethersx2.android", "com.virtualapplications.play")
    val pm = context.packageManager
    val targetPkg = candidates.firstOrNull { pkg ->
        runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
    }
    if (targetPkg == null) {
        Toast.makeText(
            context,
            "يرجى تثبيت تطبيق NetherSX2 أو AetherSX2 (أو Play!) لتشغيل ألعاب PS2 الثقيلة بثبات أعلى",
            Toast.LENGTH_LONG
        ).show()
        return false
    }
    val gameFile = localPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }
    if (gameFile != null) {
        val openedWithUri = runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                gameFile
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/octet-stream")
                setPackage(targetPkg)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(viewIntent)
            true
        }.getOrDefault(false)
        if (openedWithUri) return true
    }
    val launchOk = runCatching {
        val launchIntent = pm.getLaunchIntentForPackage(targetPkg) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        true
    }.getOrDefault(false)
    if (!launchOk) {
        Toast.makeText(context, "تعذر فتح المحاكي الخارجي", Toast.LENGTH_SHORT).show()
    }
    return launchOk
}

@Composable
private fun Ps1EmbeddedStageBox(
    selectedGame: Ps1GameItem?,
    isGameRunning: Boolean,
    isEmulatorLoading: Boolean,
    loadingStatusText: String,
    isFullscreenPlay: Boolean,
    emulatorErrorText: String,
    downloadProgressPct: Int? = null,
    downloadBytes: Pair<Long, Long>? = null,
    isRemoteHostBroadcast: Boolean = false,
    canControlGameRoom: Boolean = true,
    isHost: Boolean = canControlGameRoom,
    mirrorFrameBitmap: ImageBitmap? = null,
    isHostGamePaused: Boolean = false,
    onHostSurfaceReady: (GameSurfaceView) -> Unit = {},
    height: androidx.compose.ui.unit.Dp,
    isDark: Boolean,
    onDismissError: () -> Unit = {},
    onLaunchExternalPs2: (String) -> Unit = {},
    downloadErrorText: String = "",
    onRetryDownload: () -> Unit = {},
    onPlayClick: () -> Unit,
    onOpenStoreClick: () -> Unit
) {
    val coverModel: Any? = remember(selectedGame?.localCoverPath, selectedGame?.coverUrl) {
        when {
            !selectedGame?.localCoverPath.isNullOrBlank() && File(selectedGame!!.localCoverPath).exists() -> File(selectedGame.localCoverPath)
            !selectedGame?.coverUrl.isNullOrBlank() -> selectedGame!!.coverUrl
            else -> null
        }
    }
    val isNdsGameActive = remember(selectedGame?.platform, isGameRunning) {
        val p = selectedGame?.platform?.trim()?.lowercase().orEmpty()
        p == "nds" || p == "ds" || p == "nds_desmume" || (isGameRunning && NativeCoreBridge.safeIsNdsCore())
    }

    DisplayEnhancementEffect()
    val clarityNow = DisplayEnhancementPrefs.clarityState

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF050A18))
            .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp))
            .displayClarityFilter(clarityNow),
        contentAlignment = Alignment.Center
    ) {
        when {
            isGameRunning && !isFullscreenPlay && mirrorFrameBitmap != null && !isHost -> {
                // Exact live Host screen mirror while guest core finishes initial savestate lock
                Image(
                    bitmap = mirrorFrameBitmap,
                    contentDescription = "شاشة المضيف",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().background(Color.Black)
                )
            }

            isGameRunning && !isFullscreenPlay -> {
                // Clean pure GameSurfaceView — zero overlay buttons or touch controls inside the video display
                AndroidView(
                    factory = { ctx ->
                        GameSurfaceView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            isTouchPointerEnabled = isNdsGameActive
                            onHostSurfaceReady(this)
                        }
                    },
                    update = { sv ->
                        sv.isTouchPointerEnabled = isNdsGameActive
                        onHostSurfaceReady(sv)
                        if (runCatching { sv.holder?.surface?.isValid == true }.getOrDefault(false)) {
                            NativeCoreBridge.safeSetSurface(sv.holder.surface)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            isGameRunning && isFullscreenPlay -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Fullscreen, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(36.dp))
                    Text(
                        text = if (isHostGamePaused) "اللعبة متوقفة مؤقتاً" else "اللعبة تعمل حالياً بملء الشاشة",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White
                    )
                }
            }

            downloadProgressPct != null && selectedGame != null -> {
                if (mirrorFrameBitmap != null) {
                    Image(
                        bitmap = mirrorFrameBitmap,
                        contentDescription = "بث المضيف المباشر",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (coverModel != null) {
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
                        .background(Color.Black.copy(alpha = if (mirrorFrameBitmap != null) 0.50f else 0.72f))
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 16.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF2563EB).copy(alpha = 0.9f)
                    ) {
                        Text(
                            text = if (isRemoteHostBroadcast) "المضيف يبث هذه اللعبة الآن" else "جاري تحميل اللعبة",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = selectedGame.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    LinearProgressIndicator(
                        progress = { (downloadProgressPct.coerceIn(0, 100)) / 100f },
                        color = Color(0xFF38BDF8),
                        trackColor = Color.White.copy(alpha = 0.22f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                    val doneStr = downloadBytes?.first?.let { Ps1GamesManager.formatFileSize(it) } ?: "0 KB"
                    val totalStr = downloadBytes?.second?.takeIf { it > 0L }?.let { Ps1GamesManager.formatFileSize(it) }
                        ?: Ps1GamesManager.formatFileSize(selectedGame.fileSize)
                    Text(
                        text = "جاري التحميل للمزامنة: ${downloadProgressPct.coerceIn(0, 100)}% • $doneStr / $totalStr",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFFBAE6FD),
                        textAlign = TextAlign.Center
                    )
                }
            }

            isEmulatorLoading -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    CircularProgressIndicator(color = Color(0xFF60A5FA), strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                    Text(
                        text = loadingStatusText.ifBlank { "جاري تشغيل اللعبة..." },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White,
                        textAlign = TextAlign.Center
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
                    if (emulatorErrorText.isNotBlank() || downloadErrorText.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF450A0A).copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = if (downloadErrorText.isNotBlank()) downloadErrorText else emulatorErrorText,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = Color(0xFFFECACA),
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = onDismissError,
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "إغلاق التنبيه",
                                            tint = Color(0xFFFCA5A5),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                if (downloadErrorText.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = onRetryDownload,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.85f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = null,
                                            tint = Color(0xFF7DD3FC),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = "إعادة المحاولة",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = Color(0xFFBAE6FD)
                                        )
                                    }
                                }
                                if (selectedGame.platform.equals("ps2", ignoreCase = true) ||
                                    emulatorErrorText.contains("PS2", ignoreCase = true) ||
                                    emulatorErrorText.contains("Play!", ignoreCase = true)
                                ) {
                                    OutlinedButton(
                                        onClick = { onLaunchExternalPs2(selectedGame.localPath) },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.85f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.OpenInNew,
                                            contentDescription = null,
                                            tint = Color(0xFF7DD3FC),
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = "تشغيل عبر AetherSX2 / NetherSX2",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = Color(0xFFBAE6FD)
                                        )
                                    }
                                }
                            }
                        }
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
                        if (canControlGameRoom) {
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
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    Text("بانتظار المضيف", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                }
                            }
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
                        text = if (canControlGameRoom) "بانتظار اختيار لعبة PS1" else "بانتظار المضيف لبدء اللعبة",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (canControlGameRoom) {
                            "افتح «متجر الألعاب» داخل تبويب الألعاب لتحميل الألعاب والبدء مباشرة"
                        } else {
                            "ستظهر شاشة اللعبة تلقائياً فور تشغيلها من المضيف أو المشرف"
                        },
                        fontSize = 11.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF94A3B8),
                        textAlign = TextAlign.Center
                    )
                    if (canControlGameRoom) {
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
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFFCBD5E1), modifier = Modifier.size(14.dp))
                                Text("متجر الألعاب مقفول للضيف", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFFE2E8F0))
                            }
                        }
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
    canControlGameRoom: Boolean = true,
    isDark: Boolean,
    onOpenGameStore: () -> Unit,
    onSelectGame: (Ps1GameItem) -> Unit,
    onPlayGame: (Ps1GameItem) -> Unit,
    onDeleteGame: (Ps1GameItem) -> Unit
) {
    val tokens = appTokens()
    if (!canControlGameRoom) {
        Box(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isDark) DarkSurface else Color.White,
                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(30.dp))
                    Text(
                        text = "الألعاب ومتجر الألعاب مقفول للضيف",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "متاح للمضيف والمشرفين فقط. ستظهر لعبة المضيف على شاشتك تلقائياً.",
                        fontSize = 11.sp,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        return
    }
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

                                // Play / Lock badge corner
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(7.dp)
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isRunning -> Color(0xFF16A34A)
                                                !canControlGameRoom -> Color(0xFF475569).copy(alpha = 0.88f)
                                                else -> Color(0xFF2563EB).copy(alpha = 0.92f)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = when {
                                            isRunning -> Icons.Default.GraphicEq
                                            !canControlGameRoom -> Icons.Default.Lock
                                            else -> Icons.Default.PlayArrow
                                        },
                                        contentDescription = if (canControlGameRoom) "تشغيل" else "مقيد للمضيف",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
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
private fun Ps1PlayerSlotsCard(
    roomUsers: List<YouTubeRoomUser>,
    currentUserId: String,
    isHost: Boolean,
    isStealthMode: Boolean,
    p1UserId: String,
    p1UserName: String,
    p2UserId: String,
    p2UserName: String,
    isDark: Boolean,
    onAssignSlot: (YouTubeRoomUser, Int) -> Unit,
    onClearSlot: (Int) -> Unit,
    onRequestSlot: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isDark) DarkSurface else Color.White,
        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                    Text(
                        text = "توزيع اللاعبين (P1 / P2)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                    )
                }
                Text(
                    text = if (isHost) "اختر من هو P1 و P2" else "مزامنة مباشرة",
                    fontSize = 9.5.sp,
                    fontFamily = TajawalFontFamily,
                    color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // P1 Slot Box
                val p1Assigned = p1UserId.isNotBlank()
                val isMeP1 = p1Assigned && p1UserId.equals(currentUserId, true)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isMeP1) Color(0xFF2563EB).copy(alpha = 0.16f) else if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, if (p1Assigned) Color(0xFF2563EB) else if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("اللاعب 1 (P1)", fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB))
                            Text(
                                text = if (p1Assigned) p1UserName.ifBlank { "لاعب" } else "غير محدد",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isHost && p1Assigned) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "إزالة P1",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(16.dp).clickable { onClearSlot(1) }
                            )
                        } else if (!isHost && !isStealthMode && !isMeP1) {
                            Text(
                                text = "طلب",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF2563EB),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF2563EB).copy(alpha = 0.14f))
                                    .clickable { onRequestSlot(1) }
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // P2 Slot Box
                val p2Assigned = p2UserId.isNotBlank()
                val isMeP2 = p2Assigned && p2UserId.equals(currentUserId, true)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isMeP2) Color(0xFF059669).copy(alpha = 0.16f) else if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, if (p2Assigned) Color(0xFF059669) else if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("اللاعب 2 (P2)", fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, fontFamily = TajawalFontFamily, color = Color(0xFF059669))
                            Text(
                                text = if (p2Assigned) p2UserName.ifBlank { "لاعب" } else "غير محدد",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isHost && p2Assigned) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "إزالة P2",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(16.dp).clickable { onClearSlot(2) }
                            )
                        } else if (!isHost && !isStealthMode && !isMeP2) {
                            Text(
                                text = "طلب",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF059669),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF059669).copy(alpha = 0.14f))
                                    .clickable { onRequestSlot(2) }
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            if (isHost && roomUsers.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(roomUsers, key = { "slot_${it.id}" }) { user ->
                        val isP1 = p1UserId.equals(user.id, true)
                        val isP2 = p2UserId.equals(user.id, true)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isDark) Color(0xFF0F172A) else Color(0xFFF1F5F9),
                            border = BorderStroke(0.8.dp, if (isDark) DarkBorder else Color(0xFFE2E8F0))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = user.name.take(10),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                    maxLines = 1
                                )
                                Text(
                                    text = "P1",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isP1) Color.White else Color(0xFF2563EB),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isP1) Color(0xFF2563EB) else Color(0xFF2563EB).copy(alpha = 0.14f))
                                        .clickable { onAssignSlot(user, 1) }
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                                Text(
                                    text = "P2",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isP2) Color.White else Color(0xFF059669),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isP2) Color(0xFF059669) else Color(0xFF059669).copy(alpha = 0.14f))
                                        .clickable { onAssignSlot(user, 2) }
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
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
    myPlayerSlot: Int = 0,
    isHost: Boolean = false,
    p1Name: String = "",
    p2Name: String = "",
    syncStatusLabel: String = "",
    controllerStyle: EmulatorControllerStyle,
    movementMode: MovementPadMode,
    videoQualityMode: Int,
    showTouchControls: Boolean,
    dpadScale: Float,
    actionScale: Float,
    controlsAlpha: Float,
    hapticEnabled: Boolean,
    onControllerStyleChange: (EmulatorControllerStyle) -> Unit,
    onMovementModeChange: (MovementPadMode) -> Unit,
    onVideoQualityChange: (Int) -> Unit,
    onVirtualPadMaskChange: (Int) -> Unit,
    onToggleTouchControls: (Boolean) -> Unit,
    onDpadScaleChange: (Float) -> Unit,
    onActionScaleChange: (Float) -> Unit,
    onControlsAlphaChange: (Float) -> Unit,
    onHapticChange: (Boolean) -> Unit,
    onResyncNow: () -> Unit = {},
    onResetDefaults: () -> Unit,
    onFullscreenToggle: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var showPadSettings by remember { mutableStateOf(false) }
    val pressedBits = remember { mutableStateMapOf<Int, Boolean>() }
    var directionMask by remember { mutableIntStateOf(0) }

    fun setBit(bit: Int, pressed: Boolean) {
        if (pressedBits[bit] == pressed) return
        pressedBits[bit] = pressed
        onVirtualPadMaskChange(mergePadMask(pressedBits, directionMask))
        if (pressed && hapticEnabled) {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    fun updateDirection(newDir: Int) {
        if (directionMask == newDir) return
        directionMask = newDir
        onVirtualPadMaskChange(mergePadMask(pressedBits, newDir))
        if (newDir != 0 && hapticEnabled) {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pressedBits.clear()
            directionMask = 0
            onVirtualPadMaskChange(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // SINGLE UNIFIED SLEEK ICON-ONLY CONTROLLER TOOLBAR (no text clutter, no overlapping buttons)
        ControllerQuickSwitcherBar(
            selectedStyle = controllerStyle,
            movementMode = movementMode,
            isDark = isDark,
            compact = false,
            isGameRunning = isGameRunning,
            showPadSettings = showPadSettings,
            onSelectStyle = onControllerStyleChange,
            onMovementModeChange = onMovementModeChange,
            onResyncNow = onResyncNow,
            onFullscreenToggle = onFullscreenToggle,
            onSettingsClick = { showPadSettings = !showPadSettings }
        )

        // MULTI-CONSOLE VIRTUAL CONTROLLER (PS / SEGA 6-BTN / NINTENDO / ARCADE + 8-WAY DIAGONAL D-PAD OR CIRCULAR STICK)
        MultiConsoleControllerDeck(
            style = controllerStyle,
            movementMode = movementMode,
            pressedBits = pressedBits,
            directionMask = directionMask,
            isGameRunning = isGameRunning,
            dpadScale = dpadScale,
            actionScale = actionScale,
            controlsAlpha = 1f,
            transparentOverlay = false,
            onSetBit = { bit, pressed -> setBit(bit, pressed) },
            onDirectionMaskChange = { updateDirection(it) }
        )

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

                    VideoQualitySelectorSection(
                        selectedQualityCode = videoQualityMode,
                        isDark = isDark,
                        onSelectQuality = onVideoQualityChange
                    )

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
    emulators: List<EmulatorPlatform> = emptyList(),
    isLoading: Boolean,
    errorText: String,
    downloadProgressMap: Map<String, Int>,
    downloadBytesMap: Map<String, Pair<Long, Long>>,
    activeIds: Set<String>,
    canControlGameRoom: Boolean = true,
    isDark: Boolean,
    onRefresh: () -> Unit,
    onDownload: (Ps1GameItem) -> Unit,
    onCancelDownload: (String) -> Unit,
    onPlayDownloaded: (Ps1GameItem) -> Unit,
    onDeleteDownloaded: (Ps1GameItem) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedPlatform by remember { mutableStateOf("all") }
    var selectedCategory by remember { mutableStateOf("الكل") }

    val platformLabelMap = remember(emulators) {
        val base = linkedMapOf(
            "ps1" to "PS1",
            "ps2" to "PS2",
            "genesis" to "سيجا",
            "sega" to "سيجا",
            "megadrive" to "سيجا",
            "snes" to "SNES",
            "nes" to "NES",
            "gba" to "GBA",
            "gbc" to "GBC",
            "gb" to "GB",
            "n64" to "N64",
            "psp" to "PSP",
            "nds" to "NDS",
            "ds" to "NDS",
            "dreamcast" to "Dreamcast",
            "dc" to "Dreamcast",
            "atari2600" to "Atari",
            "arcade" to "Arcade"
        )
        emulators.forEach { emu ->
            val pid = emu.id.trim().lowercase()
            if (pid.isNotBlank()) base[pid] = emu.shortName.ifBlank { emu.name.ifBlank { pid.uppercase() } }
        }
        base
    }

    val platformTabs = remember(games, emulators, platformLabelMap) {
        val counts = games.groupingBy { it.platform.trim().lowercase().ifBlank { "ps1" } }.eachCount()
        val orderedIds = buildList {
            emulators.forEach { emu ->
                val id = emu.id.trim().lowercase()
                if (id.isNotBlank() && !contains(id)) add(id)
            }
            counts.keys.forEach { id ->
                if (!contains(id)) add(id)
            }
        }
        listOf(Triple("all", "الكل", games.size)) + orderedIds.map { id ->
            Triple(id, platformLabelMap[id] ?: id.uppercase(), counts[id] ?: 0)
        }.filter { it.third > 0 || emulators.any { e -> e.id.equals(it.first, ignoreCase = true) } }
    }

    val platformScopedGames = remember(games, selectedPlatform) {
        if (selectedPlatform == "all") games
        else games.filter { g ->
            val gp = g.platform.trim().lowercase().ifBlank { "ps1" }
            gp == selectedPlatform || (selectedPlatform == "genesis" && (gp == "sega" || gp == "megadrive"))
        }
    }

    val categories = remember(platformScopedGames) {
        listOf("الكل") + platformScopedGames.map { it.category }.filter { it.isNotBlank() }.distinct()
    }

    val filtered = remember(platformScopedGames, searchQuery, selectedCategory) {
        val q = searchQuery.trim()
        platformScopedGames.filter { g ->
            (selectedCategory == "الكل" || g.category == selectedCategory) &&
                (q.isEmpty() || g.title.contains(q, true) || g.description.contains(q, true) || g.category.contains(q, true) || g.platform.contains(q, true))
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

                    // Emulator platform divider tabs (PS1, Sega, SNES, NES, GBA, etc.)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(platformTabs, key = { it.first }) { (pid, label, count) ->
                            val active = pid == selectedPlatform
                            Surface(
                                onClick = {
                                    selectedPlatform = pid
                                    selectedCategory = "الكل"
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) Color(0xFF1D4ED8) else (if (isDark) DarkSurface else Color.White),
                                border = BorderStroke(1.2.dp, if (active) Color(0xFF38BDF8) else (if (isDark) DarkBorder else Color(0xFFBFDBFE)))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pid == "all") Icons.Default.Apps else Icons.Default.VideogameAsset,
                                        contentDescription = null,
                                        tint = if (active) Color.White else Color(0xFF2563EB),
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "$label ($count)",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (active) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF1E293B))
                                    )
                                }
                            }
                        }
                    }

                    if (categories.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(categories) { cat ->
                                val active = cat == selectedCategory
                                Surface(
                                    onClick = { selectedCategory = cat },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (active) Color(0xFF2563EB).copy(alpha = 0.16f) else (if (isDark) DarkSurface else Color.White),
                                    border = BorderStroke(1.dp, if (active) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE)))
                                ) {
                                    Text(
                                        text = cat,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (active) Color(0xFF2563EB) else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }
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
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 10.dp)
                            ) {
                                items(filtered, key = { it.id }) { game ->
                                    val isDownloading = activeIds.contains(game.id)
                                    val progressPct = downloadProgressMap[game.id] ?: 0
                                    val bytesPair = downloadBytesMap[game.id]
                                    val isDownloaded = game.isDownloaded && game.localPath.isNotBlank() && File(game.localPath).exists()

                                    Surface(
                                        onClick = {
                                            if (isDownloaded) onPlayDownloaded(game)
                                            else if (!isDownloading) onDownload(game)
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isDark) DarkSurface else Color.White,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isDownloaded) Color(0xFF22C55E).copy(alpha = 0.65f) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                                        ),
                                        shadowElevation = 2.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            // Compact Square Cover Box
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f)
                                                    .clip(RoundedCornerShape(12.dp))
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
                                                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(30.dp))
                                                }

                                                // Subtle size tag at bottom-start
                                                if (game.fileSize > 0L) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.BottomStart)
                                                            .padding(4.dp)
                                                            .background(Color.Black.copy(alpha = 0.66f), RoundedCornerShape(6.dp))
                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    ) {
                                                        Text(
                                                            text = Ps1GamesManager.formatFileSize(game.fileSize),
                                                            fontSize = 8.5.sp,
                                                            fontFamily = TajawalFontFamily,
                                                            color = Color.White,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }

                                                // Downloaded status badge or Delete icon on top corner
                                                if (isDownloaded) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(4.dp)
                                                            .size(20.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xFF16A34A)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                                                    }
                                                }
                                            }

                                            // Sleek Title Directly Underneath the Square Cover
                                            Text(
                                                text = game.title,
                                                fontSize = 11.sp,
                                                lineHeight = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = if (isDark) DarkTextPrimary else Color(0xFF0F172A),
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                minLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
                                            )

                                            // Compact Footer Action / Progress
                                            when {
                                                isDownloading -> {
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        LinearProgressIndicator(
                                                            progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                                                            color = Color(0xFF2563EB),
                                                            trackColor = if (isDark) DarkBorder else Color(0xFFDBEAFE),
                                                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                                                        )
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = if (bytesPair != null && bytesPair.second > 0L) "$progressPct%" else "...",
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = Color(0xFF2563EB)
                                                            )
                                                            Text(
                                                                text = "إلغاء",
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                fontFamily = TajawalFontFamily,
                                                                color = Color(0xFFDC2626),
                                                                modifier = Modifier.clickable { onCancelDownload(game.id) }
                                                            )
                                                        }
                                                    }
                                                }

                                                isDownloaded -> {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (canControlGameRoom) {
                                                            Surface(
                                                                onClick = { onPlayDownloaded(game) },
                                                                shape = RoundedCornerShape(9.dp),
                                                                color = Color(0xFF16A34A),
                                                                modifier = Modifier.weight(1f).height(28.dp)
                                                            ) {
                                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                                                    Spacer(modifier = Modifier.width(2.dp))
                                                                    Text("تشغيل", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                                                                }
                                                            }
                                                        } else {
                                                            Surface(
                                                                shape = RoundedCornerShape(9.dp),
                                                                color = if (isDark) Color(0xFF1E293B) else Color(0xFFF1F5F9),
                                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                                                                modifier = Modifier.weight(1f).height(28.dp)
                                                            ) {
                                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                                                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(12.dp))
                                                                    Spacer(modifier = Modifier.width(2.dp))
                                                                    Text("محملة ✓", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                                                                }
                                                            }
                                                        }
                                                        Surface(
                                                            onClick = { onDeleteDownloaded(game) },
                                                            shape = RoundedCornerShape(9.dp),
                                                            color = Color(0xFFFEF2F2),
                                                            border = BorderStroke(1.dp, Color(0xFFFECACA)),
                                                            modifier = Modifier.size(28.dp)
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFDC2626), modifier = Modifier.size(14.dp))
                                                            }
                                                        }
                                                    }
                                                }

                                                else -> {
                                                    Surface(
                                                        onClick = { onDownload(game) },
                                                        shape = RoundedCornerShape(9.dp),
                                                        color = Color(0xFF2563EB),
                                                        modifier = Modifier.fillMaxWidth().height(28.dp)
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                                            Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                                                            Spacer(modifier = Modifier.width(4.dp))
                                                            Text("تحميل", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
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
    }
}

private fun findActivityForOrientation(context: Context): Activity? {
    var current: Context? = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private data class HudChatEntry(
    val msg: YouTubeChatMessage,
    val expiresAtMs: Long,
    val fadingOut: Boolean = false
)

@Composable
private fun FullscreenSocialHudOverlay(
    roomUsers: List<YouTubeRoomUser>,
    chatMessages: List<YouTubeChatMessage>,
    currentUserId: String,
    isLocalTalking: Boolean,
    isLocalCameraActive: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision

    // Track recent non-system chat messages and softly fade them out after 10 seconds
    val recentHudChats = remember { mutableStateListOf<HudChatEntry>() }
    val seenMessageIds = remember { mutableSetOf<String>() }
    val latestMsgId = chatMessages.lastOrNull()?.id
    LaunchedEffect(chatMessages.size, latestMsgId) {
        val now = System.currentTimeMillis()
        // On first mount, seed seen IDs so old history doesn't spam fullscreen on entry
        if (seenMessageIds.isEmpty()) {
            chatMessages.forEach { seenMessageIds.add(it.id) }
            return@LaunchedEffect
        }
        var addedAny = false
        for (m in chatMessages.takeLast(6)) {
            if (seenMessageIds.add(m.id)) {
                if (!m.id.startsWith("sys_") && m.text.isNotBlank()) {
                    recentHudChats.add(HudChatEntry(msg = m, expiresAtMs = now + 10_000L))
                    addedAny = true
                }
            }
        }
        if (addedAny) {
            while (recentHudChats.size > 3) {
                recentHudChats.removeAt(0)
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400L)
            if (recentHudChats.isEmpty()) continue
            val now = System.currentTimeMillis()
            for (i in recentHudChats.indices) {
                val item = recentHudChats[i]
                if (!item.fadingOut && item.expiresAtMs - now <= 450L) {
                    recentHudChats[i] = item.copy(fadingOut = true)
                }
            }
            recentHudChats.removeAll { it.expiresAtMs <= now }
        }
    }

    val speakingBlue = Color(0xFF3B82F6)
    val speakingBlueBg = Color(0xCC1E3A8A)
    val silentYellow = Color(0xFFFACC15)
    val silentYellowBg = Color(0xB3422006)

    val sortedUsers = remember(roomUsers.toList(), isLocalTalking, currentUserId) {
        roomUsers.sortedByDescending { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            if (isMe) (isLocalTalking && !u.isMutedVoice) else (u.isSpeaking && !u.isMutedVoice)
        }
    }
    val activeCameraUsers = remember(roomUsers.toList(), isLocalCameraActive, currentUserId, zegoStreamRev) {
        roomUsers.filter { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            if (isMe) isLocalCameraActive
            else (u.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(u.id))
        }
    }

    Column(
        modifier = modifier.widthIn(max = 186.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 1. Voice participants: small avatar + name; BLUE when speaking, YELLOW when silent
        sortedUsers.take(5).forEach { user ->
            val isMe = user.id.equals(currentUserId, ignoreCase = true)
            val isSpeakingNow = if (isMe) (isLocalTalking && !user.isMutedVoice) else (user.isSpeaking && !user.isMutedVoice)
            val borderCol = if (isSpeakingNow) speakingBlue else silentYellow
            val bgCol = if (isSpeakingNow) speakingBlueBg else silentYellowBg
            val avatarModel = remember(user.id, user.name, user.avatarUrl) {
                CloudflareClient.resolveAvatarModel(context, user.avatarUrl, user.id, user.name)
            }
            val hasAvatar = avatarModel.toString().isNotBlank()

            Surface(
                shape = RoundedCornerShape(50),
                color = bgCol,
                border = BorderStroke(1.2.dp, borderCol)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(user.avatarBg.copy(alpha = 0.85f))
                            .border(1.dp, borderCol, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = user.name.take(1).ifBlank { "ل" },
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = TajawalFontFamily
                        )
                        if (hasAvatar) {
                            AsyncImage(
                                model = avatarModel,
                                contentDescription = user.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Text(
                        text = user.name.substringBefore(" ").take(10),
                        fontSize = 9.5.sp,
                        fontWeight = if (isSpeakingNow) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSpeakingNow) Color.White else Color(0xFFFEF08A),
                        fontFamily = TajawalFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 76.dp)
                    )

                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(borderCol, CircleShape)
                    )
                }
            }
        }

        // 2. Small live camera squares in the same side column
        if (activeCameraUsers.isNotEmpty()) {
            Spacer(modifier = Modifier.height(1.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.Top
            ) {
                activeCameraUsers.take(2).forEach { camUser ->
                    val isMe = camUser.id.equals(currentUserId, ignoreCase = true)
                    val isSpeakingNow = if (isMe) (isLocalTalking && !camUser.isMutedVoice) else (camUser.isSpeaking && !camUser.isMutedVoice)
                    val borderCol = if (isSpeakingNow) speakingBlue else silentYellow

                    key(camUser.id) {
                        Box(
                            modifier = Modifier
                                .size(width = 62.dp, height = 78.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF090E1A))
                                .border(1.5.dp, borderCol, RoundedCornerShape(10.dp))
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).also { tv ->
                                        if (isMe) ZegoCallManager.attachWatchPartyLocalView(tv)
                                        else ZegoCallManager.attachWatchPartyRemoteView(camUser.id, tv)
                                    }
                                },
                                update = { tv ->
                                    if (zegoStreamRev >= 0) {
                                        if (isMe) ZegoCallManager.attachWatchPartyLocalView(tv)
                                        else ZegoCallManager.attachWatchPartyRemoteView(camUser.id, tv)
                                    }
                                },
                                onRelease = {
                                    if (isMe) ZegoCallManager.attachWatchPartyLocalView(null)
                                    else ZegoCallManager.attachWatchPartyRemoteView(camUser.id, null)
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .background(Color(0x99000000))
                                    .padding(horizontal = 3.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = camUser.name.substringBefore(" ").take(8),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSpeakingNow) Color(0xFFBFDBFE) else Color(0xFFFEF08A),
                                    fontFamily = TajawalFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Soft translucent live chat notifications in the same side column
        if (recentHudChats.isNotEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            recentHudChats.forEach { entry ->
                val msg = entry.msg
                val senderRecord = roomUsers.firstOrNull { it.name.equals(msg.sender, ignoreCase = true) }
                val senderAvatarModel = remember(senderRecord?.id, msg.sender, senderRecord?.avatarUrl) {
                    if (senderRecord != null) {
                        CloudflareClient.resolveAvatarModel(context, senderRecord.avatarUrl, senderRecord.id, senderRecord.name)
                    } else {
                        CloudflareClient.resolveAvatarModel(context, "", msg.sender, msg.sender)
                    }
                }
                val hasSenderAvatar = senderAvatarModel.toString().isNotBlank()

                key(msg.id) {
                    val visState = remember {
                        androidx.compose.animation.core.MutableTransitionState(false)
                    }
                    LaunchedEffect(entry.fadingOut) {
                        visState.targetState = !entry.fadingOut
                    }
                    AnimatedVisibility(
                        visibleState = visState,
                        enter = fadeIn(animationSpec = tween(250)),
                        exit = fadeOut(animationSpec = tween(350))
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x940F172A),
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier.widthIn(max = 182.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(msg.avatarColor.copy(alpha = 0.85f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = msg.sender.take(1).ifBlank { "ع" },
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        fontFamily = TajawalFontFamily
                                    )
                                    if (hasSenderAvatar) {
                                        AsyncImage(
                                            model = senderAvatarModel,
                                            contentDescription = msg.sender,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = msg.sender.substringBefore(" ").take(12),
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF93C5FD),
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = msg.text,
                                        fontSize = 9.5.sp,
                                        lineHeight = 12.sp,
                                        color = Color.White.copy(alpha = 0.92f),
                                        fontFamily = TajawalFontFamily,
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
    }
}

