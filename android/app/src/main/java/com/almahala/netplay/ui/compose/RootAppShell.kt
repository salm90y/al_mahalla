package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.Intent
import android.widget.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.AppUpdateActivity
import com.almahala.netplay.CallActivity
import com.almahala.netplay.network.AccountSyncManager
import com.almahala.netplay.network.AppInfoHelper
import com.almahala.netplay.network.AppUpdateManager
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.delay

@Composable
fun RootAppShell() {
    val navController = rememberNavController()
    val context = LocalContext.current

    val activeUserId = CloudflareClient.getCurrentUserId(context)

    // Start App-wide Incoming Call Watcher, Room Invites Watcher, OTA Update Check & One-Time Per-Account Sync
    LaunchedEffect(activeUserId) {
        val appCtx = context.applicationContext ?: context
        CallSignalingManager.startGlobalIncomingCallWatcher(appCtx)
        AccountSyncManager.startSyncIfNeeded(appCtx)
        AppUpdateManager.checkForUpdate(appCtx)
    }

    val pendingRoomInvites = remember { mutableStateListOf<RoomInviteItem>() }
    val dismissedRoomInviteIds = remember(activeUserId) { mutableStateListOf<String>() }

    LaunchedEffect(activeUserId) {
        val appCtx = context.applicationContext ?: context
        if (activeUserId.isBlank() || activeUserId == "user_me") return@LaunchedEffect
        var flagRefreshTick = 0
        while (true) {
            if (flagRefreshTick % 3 == 0) {
                CloudflareClient.refreshCurrentUserFlags(appCtx)
            }
            flagRefreshTick++
            YouTubeRoomManager.fetchPendingRoomInvites(appCtx) { fetchedInvites ->
                val liveRoute = navController.currentBackStackEntry?.destination?.route.orEmpty()
                val activeInRoom = liveRoute.startsWith("youtube_room") ||
                    liveRoute.startsWith("movies_room") ||
                    liveRoute.startsWith("tv_room") ||
                    liveRoute.startsWith("m3u_room")
                val filtered = fetchedInvites.filter { inv ->
                    !dismissedRoomInviteIds.contains(inv.id) &&
                        !(activeInRoom && RoomNavState.activeRoomId == inv.roomId)
                }
                pendingRoomInvites.clear()
                pendingRoomInvites.addAll(filtered)
            }
            delay(5000)
        }
    }

    val pendingOpenChat = com.almahala.netplay.DashboardActivity.pendingOpenChat
    LaunchedEffect(pendingOpenChat) {
        if (pendingOpenChat != null) {
            val (chatId, chatName) = pendingOpenChat
            com.almahala.netplay.DashboardActivity.pendingOpenChat = null
            if (chatId.isNotBlank()) {
                val encoded = try { java.net.URLEncoder.encode(chatName.ifBlank { chatId }, "UTF-8") } catch (_: Exception) { chatName }
                try {
                    navController.navigate("chat_detail/$chatId/$encoded") {
                        launchSingleTop = true
                    }
                } catch (_: Exception) {}
            }
        }
    }

    val incomingCall = CallSignalingManager.globalIncomingCall
    val activeCallSession = CallSignalingManager.currentSession
    var isAppUnlocked by remember {
        mutableStateOf(
            !(AppSettingsManager.isAppLock(context) && AppSettingsManager.getTwoStepPin(context).length >= 4)
        )
    }

    val tokens = appTokens()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        if (!isAppUnlocked) {
            AppLockPinOverlay(
                expectedPin = AppSettingsManager.getTwoStepPin(context),
                onUnlocked = { isAppUnlocked = true }
            )
            return@CompositionLocalProvider
        }
        BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = if (tokens.isBlueGlass) Color.Transparent else MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    val isLiveCallState = activeCallSession != null && CallSignalingManager.callState !in listOf(
                        com.almahala.netplay.network.CallState.IDLE,
                        com.almahala.netplay.network.CallState.ENDED,
                        com.almahala.netplay.network.CallState.REJECTED,
                        com.almahala.netplay.network.CallState.TIMEOUT,
                        com.almahala.netplay.network.CallState.FAILED
                    )
                    if ((CallActivity.isCallActive || isLiveCallState) && !CallSignalingManager.isCallDismissed(activeCallSession?.roomId.orEmpty())) {
                        OngoingCallTopBanner(
                            callerName = activeCallSession?.targetUserName ?: "مكالمة جارية",
                            duration = CallSignalingManager.formatDuration(CallSignalingManager.callDurationSeconds),
                            isVideo = activeCallSession?.isVideo ?: false,
                            onReturnToCall = {
                                val sess = CallSignalingManager.currentSession ?: return@OngoingCallTopBanner
                                val intent = Intent(context, CallActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    putExtra("callID", sess.roomId)
                                    putExtra("isVideo", sess.isVideo)
                                    putExtra("isIncoming", !sess.isOutgoing)
                                    putExtra("targetUserId", sess.targetUserId)
                                    putExtra("targetUserName", sess.targetUserName)
                                    putExtra("targetUserAvatar", sess.targetUserAvatar)
                                }
                                context.startActivity(intent)
                            },
                            onEndCall = {
                                CallSignalingManager.endCall(context)
                            }
                        )
                    }
                },
                bottomBar = {
                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentRoute = navBackStackEntry?.destination?.route
                    val isBottomTab = currentRoute in listOf(
                        BottomTab.Chat.route,
                        BottomTab.Stories.route,
                        BottomTab.Rooms.route,
                        BottomTab.Calls.route,
                        BottomTab.Friends.route
                    )
                    if (isBottomTab) {
                        AppBottomNavigationBar(navController = navController)
                    }
                }
            ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = BottomTab.Chat.route,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                composable(BottomTab.Chat.route) {
                    ChatListScreen(navController = navController)
                }
                composable(BottomTab.Stories.route) {
                    StoriesCameraScreen(navController = navController)
                }
                composable(BottomTab.Rooms.route) {
                    RoomsScreen(navController = navController)
                }
                composable(BottomTab.Calls.route) {
                    CallsScreen(navController = navController)
                }
                composable(BottomTab.Friends.route) {
                    FriendsScreen(navController = navController)
                }
                composable("friend_requests") {
                    FriendRequestsScreen(navController = navController)
                }
                composable(
                    route = "chat_detail/{chatId}",
                    arguments = listOf(
                        androidx.navigation.navArgument("chatId") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val targetUserId = backStackEntry.arguments?.getString("chatId") ?: ""
                    val resolvedAvatar = remember(targetUserId) {
                        com.almahala.netplay.network.CloudflareClient.getCachedUserAvatar(context, targetUserId, targetUserId)
                    }
                    ChatDetailScreen(
                        targetUserId = targetUserId,
                        userName = targetUserId,
                        avatarUrl = resolvedAvatar,
                        onNavigateBack = { navController.popBackStack() },
                        onOpenProfile = { uid, uname ->
                            val encoded = try { java.net.URLEncoder.encode(uname, "UTF-8") } catch (_: Exception) { uname }
                            navController.navigate("user_profile/$uid/$encoded")
                        }
                    )
                }
                composable(
                    route = "chat_detail/{chatId}/{chatName}",
                    arguments = listOf(
                        androidx.navigation.navArgument("chatId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("chatName") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val targetUserId = backStackEntry.arguments?.getString("chatId") ?: ""
                    val rawName = backStackEntry.arguments?.getString("chatName") ?: "محادثة"
                    val chatName = try { java.net.URLDecoder.decode(rawName, "UTF-8") } catch (_: Exception) { rawName }
                    val resolvedAvatar = remember(targetUserId, chatName) {
                        com.almahala.netplay.network.CloudflareClient.getCachedUserAvatar(context, targetUserId, chatName)
                    }
                    ChatDetailScreen(
                        targetUserId = targetUserId,
                        userName = chatName,
                        avatarUrl = resolvedAvatar,
                        onNavigateBack = { navController.popBackStack() },
                        onOpenProfile = { uid, uname ->
                            val encoded = try { java.net.URLEncoder.encode(uname, "UTF-8") } catch (_: Exception) { uname }
                            navController.navigate("user_profile/$uid/$encoded")
                        }
                    )
                }
                composable(
                    route = "user_profile/{userId}",
                    arguments = listOf(
                        androidx.navigation.navArgument("userId") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val userId = backStackEntry.arguments?.getString("userId") ?: ""
                    val resolvedAvatar = remember(userId) {
                        com.almahala.netplay.network.CloudflareClient.getCachedUserAvatar(context, userId, userId)
                    }
                    UserProfileDetailScreen(
                        userId = userId,
                        userName = userId,
                        avatarUrl = resolvedAvatar,
                        onNavigateBack = { navController.popBackStack() },
                        onOpenChat = { id, name ->
                            val encoded = try { java.net.URLEncoder.encode(name, "UTF-8") } catch (_: Exception) { name }
                            navController.navigate("chat_detail/$id/$encoded")
                        }
                    )
                }
                composable(
                    route = "user_profile/{userId}/{userName}",
                    arguments = listOf(
                        androidx.navigation.navArgument("userId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("userName") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val userId = backStackEntry.arguments?.getString("userId") ?: ""
                    val rawName = backStackEntry.arguments?.getString("userName") ?: userId
                    val userName = try { java.net.URLDecoder.decode(rawName, "UTF-8") } catch (_: Exception) { rawName }
                    val resolvedAvatar = remember(userId, userName) {
                        com.almahala.netplay.network.CloudflareClient.getCachedUserAvatar(context, userId, userName)
                    }
                    UserProfileDetailScreen(
                        userId = userId,
                        userName = userName,
                        avatarUrl = resolvedAvatar,
                        onNavigateBack = { navController.popBackStack() },
                        onOpenChat = { id, name ->
                            val encoded = try { java.net.URLEncoder.encode(name, "UTF-8") } catch (_: Exception) { name }
                            navController.navigate("chat_detail/$id/$encoded")
                        }
                    )
                }
                composable("youtube_lobby") {
                    RoomVisibilityGuard(category = "youtube") {
                        navController.popBackStack()
                    }
                    YouTubeLobbyScreen(
                        onBack = { navController.popBackStack() },
                        onOpenCreateRoom = {
                            try {
                                navController.navigate("youtube_create_room") {
                                    launchSingleTop = true
                                }
                            } catch (e: Throwable) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        },
                        onEnterRoom = { roomId, videoId, roomTitle, roomCode, isStealth ->
                            YouTubeRoomManager.recordVisitedRoom(
                                context = context.applicationContext,
                                roomId = roomId,
                                roomCode = roomCode,
                                title = roomTitle,
                                videoId = videoId
                            )
                            RoomNavState.setRoom(
                                roomId = roomId,
                                videoId = videoId,
                                roomTitle = roomTitle,
                                roomCode = roomCode,
                                isStealth = isStealth
                            )
                            try {
                                navController.navigate("youtube_room") {
                                    launchSingleTop = true
                                }
                            } catch (e: Throwable) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable("youtube_create_room") {
                    RoomVisibilityGuard(category = "youtube") {
                        navController.popBackStack()
                    }
                    YouTubeCreateRoomScreen(
                        onBack = { navController.popBackStack() },
                        onRoomCreated = { createdRoom, isStealth ->
                            YouTubeRoomManager.recordVisitedRoom(context.applicationContext, createdRoom)
                            RoomNavState.setRoom(
                                roomId = createdRoom.roomId,
                                videoId = createdRoom.videoId,
                                roomTitle = createdRoom.title,
                                roomCode = createdRoom.roomCode,
                                isStealth = isStealth
                            )
                            try {
                                navController.navigate("youtube_room") {
                                    launchSingleTop = true
                                    popUpTo("youtube_create_room") { inclusive = true }
                                }
                            } catch (e: Throwable) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable(
                    route = "youtube_room/{roomId}/{videoId}/{roomTitle}/{roomCode}?stealth={stealth}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("videoId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("stealth") {
                            type = androidx.navigation.NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "yt_room_default"
                    val vId = backStackEntry.arguments?.getString("videoId") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "غرفة اليوتيوب"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#YT-9024"
                    val isStealth = backStackEntry.arguments?.getBoolean("stealth") ?: false
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    YouTubeRoomScreen(
                        roomId = rId,
                        initialVideoId = vId,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = isStealth,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    route = "youtube_room/{roomId}/{videoId}/{roomTitle}/{roomCode}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("videoId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "yt_room_default"
                    val vId = backStackEntry.arguments?.getString("videoId") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "غرفة اليوتيوب"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#YT-9024"
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    YouTubeRoomScreen(
                        roomId = rId,
                        initialVideoId = vId,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = false,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("youtube_room") {
                    YouTubeRoomScreen(
                        roomId = RoomNavState.activeRoomId.ifBlank { "yt_room_default" },
                        initialVideoId = RoomNavState.activeVideoId,
                        roomTitle = RoomNavState.activeRoomTitle.ifBlank { "غرفة مشاهدة يوتيوب" },
                        roomCode = RoomNavState.activeRoomCode.ifBlank { "#YT-9024" },
                        isStealthMode = RoomNavState.isStealthMode,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("movies_lobby") {
                    RoomVisibilityGuard(category = "movies") {
                        navController.popBackStack()
                    }
                    MoviesLobbyScreen(
                        onBack = { navController.popBackStack() },
                        onEnterRoom = { roomId, streamUrl, roomTitle, roomCode, isStealth ->
                            RoomNavState.setRoom(
                                roomId = roomId,
                                streamUrl = streamUrl,
                                roomTitle = roomTitle,
                                roomCode = roomCode,
                                isStealth = isStealth
                            )
                            try {
                                navController.navigate("movies_room")
                            } catch (e: Exception) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable(
                    route = "movies_room/{roomId}/{streamUrl}/{roomTitle}/{roomCode}?stealth={stealth}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("streamUrl") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("stealth") {
                            type = androidx.navigation.NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "mov_room_default"
                    val rawUrl = backStackEntry.arguments?.getString("streamUrl") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "سينما الأفلام والمسلسلات"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#MOV-9024"
                    val isStealth = backStackEntry.arguments?.getBoolean("stealth") ?: false
                    val streamUrl = try { java.net.URLDecoder.decode(rawUrl, "UTF-8") } catch (_: Exception) { rawUrl }
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    MoviesRoomScreen(
                        roomId = rId,
                        initialStreamUrl = streamUrl,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = isStealth,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    route = "movies_room/{roomId}/{streamUrl}/{roomTitle}/{roomCode}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("streamUrl") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "mov_room_default"
                    val rawUrl = backStackEntry.arguments?.getString("streamUrl") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "سينما الأفلام والمسلسلات"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#MOV-9024"
                    val streamUrl = try { java.net.URLDecoder.decode(rawUrl, "UTF-8") } catch (_: Exception) { rawUrl }
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    MoviesRoomScreen(
                        roomId = rId,
                        initialStreamUrl = streamUrl,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = false,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("movies_room") {
                    MoviesRoomScreen(
                        roomId = RoomNavState.activeRoomId.ifBlank { "mov_room_default" },
                        initialStreamUrl = RoomNavState.activeStreamUrl,
                        roomTitle = RoomNavState.activeRoomTitle.ifBlank { "سينما الأفلام والمسلسلات" },
                        roomCode = RoomNavState.activeRoomCode.ifBlank { "#MOV-9024" },
                        isStealthMode = RoomNavState.isStealthMode,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("tv_lobby") {
                    RoomVisibilityGuard(category = "tv") {
                        navController.popBackStack()
                    }
                    TvChannelsLobbyScreen(
                        onBack = { navController.popBackStack() },
                        onEnterRoom = { roomId, streamUrl, roomTitle, roomCode, isStealth ->
                            RoomNavState.setRoom(
                                roomId = roomId,
                                streamUrl = streamUrl,
                                roomTitle = roomTitle,
                                roomCode = roomCode,
                                isStealth = isStealth
                            )
                            try {
                                navController.navigate("tv_room")
                            } catch (e: Exception) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable(
                    route = "tv_room/{roomId}/{streamUrl}/{roomTitle}/{roomCode}?stealth={stealth}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("streamUrl") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("stealth") {
                            type = androidx.navigation.NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "tv_main_sports"
                    val rawUrl = backStackEntry.arguments?.getString("streamUrl") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "بث القنوات الفضائية والرياضية"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#TV-SPORTS"
                    val isStealth = backStackEntry.arguments?.getBoolean("stealth") ?: false
                    val streamUrl = try { java.net.URLDecoder.decode(rawUrl, "UTF-8") } catch (_: Exception) { rawUrl }
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    TvChannelsRoomScreen(
                        roomId = rId,
                        initialStreamUrl = streamUrl,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = isStealth,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    route = "tv_room/{roomId}/{streamUrl}/{roomTitle}/{roomCode}",
                    arguments = listOf(
                        androidx.navigation.navArgument("roomId") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("streamUrl") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomTitle") { type = androidx.navigation.NavType.StringType },
                        androidx.navigation.navArgument("roomCode") { type = androidx.navigation.NavType.StringType }
                    )
                ) { backStackEntry ->
                    val rId = backStackEntry.arguments?.getString("roomId") ?: "tv_main_sports"
                    val rawUrl = backStackEntry.arguments?.getString("streamUrl") ?: ""
                    val rawTitle = backStackEntry.arguments?.getString("roomTitle") ?: "بث القنوات الفضائية والرياضية"
                    val rawCode = backStackEntry.arguments?.getString("roomCode") ?: "#TV-SPORTS"
                    val streamUrl = try { java.net.URLDecoder.decode(rawUrl, "UTF-8") } catch (_: Exception) { rawUrl }
                    val rTitle = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
                    val rCode = try { java.net.URLDecoder.decode(rawCode, "UTF-8") } catch (_: Exception) { rawCode }
                    TvChannelsRoomScreen(
                        roomId = rId,
                        initialStreamUrl = streamUrl,
                        roomTitle = rTitle,
                        roomCode = rCode,
                        isStealthMode = false,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("tv_room") {
                    TvChannelsRoomScreen(
                        roomId = RoomNavState.activeRoomId.ifBlank { "tv_main_sports" },
                        initialStreamUrl = RoomNavState.activeStreamUrl,
                        roomTitle = RoomNavState.activeRoomTitle.ifBlank { "بث القنوات الفضائية والرياضية" },
                        roomCode = RoomNavState.activeRoomCode.ifBlank { "#TV-SPORTS" },
                        isStealthMode = RoomNavState.isStealthMode,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("m3u_lobby") {
                    RoomVisibilityGuard(category = "m3u") {
                        navController.popBackStack()
                    }
                    M3uLobbyScreen(
                        onBack = { navController.popBackStack() },
                        onOpenCreateRoom = {
                            try {
                                navController.navigate("m3u_create_room") {
                                    launchSingleTop = true
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        },
                        onEnterRoom = { room ->
                            RoomNavState.setRoom(
                                roomId = room.roomId,
                                streamUrl = room.streamUrl,
                                roomTitle = room.title,
                                roomCode = room.roomCode,
                                isStealth = false,
                                m3uContent = room.m3uContent,
                                m3uInvitedIds = room.invitedUserIds
                            )
                            try {
                                navController.navigate("m3u_room") {
                                    launchSingleTop = true
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable("m3u_create_room") {
                    RoomVisibilityGuard(category = "m3u") {
                        navController.popBackStack()
                    }
                    M3uCreateRoomScreen(
                        onBack = { navController.popBackStack() },
                        onRoomCreated = { createdRoom ->
                            RoomNavState.setRoom(
                                roomId = createdRoom.roomId,
                                streamUrl = createdRoom.streamUrl,
                                roomTitle = createdRoom.title,
                                roomCode = createdRoom.roomCode,
                                isStealth = false,
                                m3uContent = createdRoom.m3uContent,
                                m3uInvitedIds = createdRoom.invitedUserIds
                            )
                            try {
                                navController.navigate("m3u_room") {
                                    launchSingleTop = true
                                    popUpTo("m3u_create_room") { inclusive = true }
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("RootAppShell", "Nav error: ${e.message}", e)
                            }
                        }
                    )
                }
                composable("m3u_room") {
                    M3uRoomScreen(
                        roomId = RoomNavState.activeRoomId,
                        initialStreamUrl = RoomNavState.activeStreamUrl,
                        roomTitle = RoomNavState.activeRoomTitle.ifBlank { "غرفة M3U" },
                        roomCode = RoomNavState.activeRoomCode,
                        initialM3uContent = RoomNavState.activeM3uContent,
                        initialInvitedIds = RoomNavState.activeM3uInvitedIds,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("ps1_lobby") {
                    Ps1GamesLobbyScreen(
                        onBack = { navController.popBackStack() },
                        onEnterRoom = { roomId, roomTitle, roomCode, platform, isStealth ->
                            RoomNavState.setRoom(
                                roomId = roomId,
                                streamUrl = platform,
                                roomTitle = roomTitle,
                                roomCode = roomCode,
                                isStealth = isStealth
                            )
                            navController.navigate("ps1_room") { launchSingleTop = true }
                        }
                    )
                }
                composable("ps1_room") {
                    Ps1GamesRoomScreen(
                        roomId = RoomNavState.activeRoomId.ifBlank { "ps1_main_arcade" },
                        roomTitle = RoomNavState.activeRoomTitle.ifBlank { "غرفة ألعاب PS1" },
                        roomCode = RoomNavState.activeRoomCode.ifBlank { "#PS1-ARCADE" },
                        isStealthMode = RoomNavState.isStealthMode,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable("admin_dashboard") {
                    AdminDashboardScreen(navController = navController)
                }
                composable("notifications") {
                    NotificationsScreen(navController = navController)
                }
                composable("login") {
                    var pendingSetupUser by remember { mutableStateOf<com.almahala.netplay.UserProfile?>(null) }
                    var showSetupInShell by remember { mutableStateOf(false) }

                    if (showSetupInShell) {
                        ProfileSetupScreen(
                            initialUser = pendingSetupUser,
                            onCompleted = {
                                showSetupInShell = false
                                AccountSyncManager.startSyncIfNeeded(context)
                                com.almahala.netplay.network.HeartbeatManager.startHeartbeat(context)
                                com.almahala.netplay.network.HeartbeatManager.forceImmediateHeartbeat(context)
                                navController.navigate(BottomTab.Rooms.route) {
                                    popUpTo(0)
                                }
                            }
                        )
                    } else {
                        LoginScreen(
                            onLoginSuccess = {
                                AccountSyncManager.startSyncIfNeeded(context)
                                com.almahala.netplay.network.HeartbeatManager.startHeartbeat(context)
                                com.almahala.netplay.network.HeartbeatManager.forceImmediateHeartbeat(context)
                                navController.navigate(BottomTab.Rooms.route) {
                                    popUpTo(0)
                                }
                            },
                            onRegisterSuccess = { newUser ->
                                pendingSetupUser = newUser
                                showSetupInShell = true
                            }
                        )
                    }
                }
            }
        }

            // First-Login Account Sync Progress Counter Banner (عداد التحميل)
            AnimatedVisibility(
                visible = AccountSyncManager.showSyncBanner,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = tokens.surfaceSolid),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                    border = BorderStroke(1.dp, tokens.border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "حفظ ومزامنة المحادثات والملفات",
                                fontFamily = TajawalFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = tokens.textPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.primarySoft
                            ) {
                                Text(
                                    text = "${AccountSyncManager.progressPercent}% (${AccountSyncManager.completedItems}/${AccountSyncManager.totalItems})",
                                    fontFamily = TajawalFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = tokens.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { (AccountSyncManager.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = tokens.primary,
                            trackColor = tokens.border
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = AccountSyncManager.statusMessage,
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.sp,
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            // Global Incoming Call Alert Modal for the whole app
            if (!CallActivity.isCallActive) {
                incomingCall?.let { incCall ->
                    IncomingCallAlertModal(
                        callData = incCall,
                        onAccept = {
                            CallSignalingManager.stopAllSounds(context)
                            CallSignalingManager.dismissCallNotification(context)
                            CallSignalingManager.globalIncomingCall = null
                            val intent = Intent(context, CallActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                putExtra("callID", incCall.callRoomId)
                                putExtra("isVideo", incCall.isVideo)
                                putExtra("isIncoming", true)
                                putExtra("showIncomingUi", false)
                                putExtra("autoAccept", true)
                                putExtra("targetUserId", incCall.callerId)
                                putExtra("targetUserName", incCall.callerName)
                                putExtra("targetUserAvatar", incCall.callerAvatar)
                            }
                            context.startActivity(intent)
                        },
                        onDecline = {
                            CallSignalingManager.declineIncomingCall(
                                context = context,
                                callerId = incCall.callerId,
                                roomId = incCall.callRoomId,
                                isVideo = incCall.isVideo
                            )
                        }
                    )
                }
            }

            // Global Real-Time YouTube Room Invite Modal ("نعم / لا / تجاهل")
            val activeInvite = pendingRoomInvites.firstOrNull()
            if (activeInvite != null && !CallActivity.isCallActive) {
                val isInviteDark = isAppInDarkTheme()
                Dialog(
                    onDismissRequest = {
                        dismissedRoomInviteIds.add(activeInvite.id)
                        pendingRoomInvites.removeAll { it.id == activeInvite.id }
                        YouTubeRoomManager.respondToRoomInvite(context, activeInvite.id, "ignored")
                    },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = tokens.dialogContainer,
                            border = BorderStroke(1.2.dp, tokens.borderStrong.copy(alpha = 0.7f)),
                            shadowElevation = 12.dp,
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
                                        .size(54.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LiveTv,
                                        contentDescription = null,
                                        tint = tokens.primary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }

                                val inviteTypeLabel = when {
                                    activeInvite.roomType == "movies" || activeInvite.roomId.startsWith("mov_", ignoreCase = true) -> "دعوة إلى غرفة الأفلام والمسلسلات"
                                    activeInvite.roomType == "tv" || activeInvite.roomId.startsWith("tv_", ignoreCase = true) -> "دعوة إلى غرفة القنوات المباشرة"
                                    activeInvite.roomType == "m3u" || activeInvite.roomId.startsWith("m3u_", ignoreCase = true) -> "دعوة إلى غرفة المشاهدة الخاصة M3U"
                                    else -> "دعوة إلى غرفة مشاهدة يوتيوب"
                                }
                                Text(
                                    text = inviteTypeLabel,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.primary
                                )

                                Text(
                                    text = "${activeInvite.inviterName} يطلب منك الانضمام إلى غرفته",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary,
                                    textAlign = TextAlign.Center
                                )

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = tokens.surfaceVariant,
                                    border = BorderStroke(1.dp, tokens.border)
                                ) {
                                    val privLabel = when (activeInvite.privacyMode) {
                                        RoomPrivacyMode.PUBLIC -> "غرفة عامة"
                                        RoomPrivacyMode.FRIENDS -> "غرفة أصدقاء"
                                        RoomPrivacyMode.INVITE_ONLY, RoomPrivacyMode.ONLY_ME -> "غرفة خاصة"
                                    }
                                    Text(
                                        text = "${activeInvite.roomTitle} • $privLabel",
                                        fontSize = 11.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isInviteDark) DarkTextSecondary else Color(0xFF475569),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val inv = activeInvite
                                            dismissedRoomInviteIds.add(inv.id)
                                            pendingRoomInvites.removeAll { it.id == inv.id }
                                            YouTubeRoomManager.respondToRoomInvite(context, inv.id, "accepted")
                                            val resolvedType = inv.roomType.ifBlank {
                                                when {
                                                    inv.roomId.startsWith("mov_", ignoreCase = true) || inv.roomCode.startsWith("#MOV", ignoreCase = true) -> "movies"
                                                    inv.roomId.startsWith("tv_", ignoreCase = true) || inv.roomCode.startsWith("#TV", ignoreCase = true) -> "tv"
                                                    inv.roomId.startsWith("m3u_", ignoreCase = true) || inv.roomCode.startsWith("#M3U", ignoreCase = true) -> "m3u"
                                                    else -> "youtube"
                                                }
                                            }
                                            when (resolvedType) {
                                                "movies" -> {
                                                    MoviesRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                                                        if (latest == null) {
                                                            Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                                                            return@getRoomLatest
                                                        }
                                                        RoomNavState.setRoom(
                                                            roomId = inv.roomId,
                                                            streamUrl = latest.streamUrl,
                                                            roomTitle = latest.title.ifBlank { inv.roomTitle },
                                                            roomCode = latest.roomCode.ifBlank { inv.roomCode },
                                                            isStealth = false
                                                        )
                                                        try {
                                                            navController.navigate("movies_room") { launchSingleTop = true }
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                                "tv" -> {
                                                    TvChannelsRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                                                        if (latest == null) {
                                                            Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                                                            return@getRoomLatest
                                                        }
                                                        RoomNavState.setRoom(
                                                            roomId = inv.roomId,
                                                            streamUrl = latest.streamUrl,
                                                            roomTitle = latest.title.ifBlank { inv.roomTitle },
                                                            roomCode = latest.roomCode.ifBlank { inv.roomCode },
                                                            isStealth = false
                                                        )
                                                        try {
                                                            navController.navigate("tv_room") { launchSingleTop = true }
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                                "m3u" -> {
                                                    CloudflareClient.fetchM3uRoomLatestWithStatus(context, inv.roomId) { latest, httpCode ->
                                                        if (latest == null || httpCode == 403 || httpCode == 404) {
                                                            Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق هذه الغرفة", Toast.LENGTH_SHORT).show()
                                                            return@fetchM3uRoomLatestWithStatus
                                                        }
                                                        RoomNavState.setRoom(
                                                            roomId = inv.roomId,
                                                            streamUrl = latest.streamUrl,
                                                            roomTitle = latest.title.ifBlank { inv.roomTitle },
                                                            roomCode = latest.roomCode.ifBlank { inv.roomCode },
                                                            isStealth = false,
                                                            m3uContent = latest.m3uContent,
                                                            m3uInvitedIds = latest.invitedUserIds
                                                        )
                                                        try {
                                                            navController.navigate("m3u_room") { launchSingleTop = true }
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                                else -> {
                                                    YouTubeRoomManager.getRoomLatest(context, inv.roomId) { latest ->
                                                        if (latest == null) {
                                                            Toast.makeText(context, "انتهت صلاحية الدخول أو تم إغلاق الغرفة", Toast.LENGTH_SHORT).show()
                                                            return@getRoomLatest
                                                        }
                                                        val vId = latest.videoId
                                                        val title = latest.title.ifBlank { inv.roomTitle }
                                                        val code = latest.roomCode.ifBlank { inv.roomCode }
                                                        YouTubeRoomManager.recordVisitedRoom(
                                                            context = context.applicationContext,
                                                            roomId = inv.roomId,
                                                            roomCode = code,
                                                            title = title,
                                                            hostName = latest.hostName.ifBlank { inv.inviterName },
                                                            hostId = latest.hostId.ifBlank { inv.inviterId },
                                                            videoId = vId,
                                                            currentVideoTitle = latest.currentVideoTitle,
                                                            privacyMode = latest.privacyMode
                                                        )
                                                        RoomNavState.setRoom(
                                                            roomId = inv.roomId,
                                                            videoId = vId,
                                                            roomTitle = title,
                                                            roomCode = code,
                                                            isStealth = false
                                                        )
                                                        try {
                                                            navController.navigate("youtube_room") {
                                                                launchSingleTop = true
                                                            }
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text(
                                            text = "نعم",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = Color.White
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            dismissedRoomInviteIds.add(activeInvite.id)
                                            pendingRoomInvites.removeAll { it.id == activeInvite.id }
                                            YouTubeRoomManager.respondToRoomInvite(context, activeInvite.id, "declined")
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = if (isInviteDark) Color(0xFF450A0A).copy(alpha = 0.45f) else Color(0xFFFEF2F2),
                                            contentColor = Color(0xFFDC2626)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text(
                                            text = "لا",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                }

                                TextButton(
                                    onClick = {
                                        dismissedRoomInviteIds.add(activeInvite.id)
                                        pendingRoomInvites.removeAll { it.id == activeInvite.id }
                                        YouTubeRoomManager.respondToRoomInvite(context, activeInvite.id, "ignored")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "تجاهل الرسالة",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isInviteDark) DarkTextSecondary else Color(0xFF64748B)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Global App Startup OTA Update Prompt Dialog
            val availableUpdate = AppUpdateManager.latestUpdateState.value
            val hasAppUpdate = AppUpdateManager.hasUpdateAvailableState.value
            val updatePromptDismissed = AppUpdateManager.startupPromptDismissed.value
            if (hasAppUpdate && availableUpdate != null && !updatePromptDismissed && activeInvite == null && !CallActivity.isCallActive) {
                val isUpdateDark = isAppInDarkTheme()
                val currentVer = remember { AppInfoHelper.getVersionName(context) }
                Dialog(
                    onDismissRequest = { AppUpdateManager.startupPromptDismissed.value = true },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        securePolicy = AppSettingsManager.composeSecurePolicy()
                    )
                ) {
                    AppSettingsManager.EnforceSecureDialogWindow()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = tokens.dialogContainer,
                            border = BorderStroke(1.2.dp, tokens.borderStrong.copy(alpha = 0.7f)),
                            shadowElevation = 12.dp,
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
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SystemUpdate,
                                        contentDescription = null,
                                        tint = tokens.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }

                                Text(
                                    text = "يتوفر تحديث جديد للتطبيق",
                                    fontSize = 16.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary,
                                    textAlign = TextAlign.Center
                                )

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = tokens.surfaceVariant
                                ) {
                                    Text(
                                        text = "الإصدار الجديد: v${availableUpdate.versionName} • الحالي: v$currentVer",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = TajawalFontFamily,
                                        color = tokens.textSecondary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }

                                Text(
                                    text = availableUpdate.releaseNotes.ifBlank {
                                        "يتوفر تحديث جديد يحمل تحسينات في الأداء وإصلاحات مهمة. يُنصح بالتحديث الآن."
                                    },
                                    fontSize = 13.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary,
                                    textAlign = TextAlign.Center
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            AppUpdateManager.startupPromptDismissed.value = true
                                            context.startActivity(Intent(context, AppUpdateActivity::class.java))
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                                        modifier = Modifier
                                            .weight(1.3f)
                                            .height(44.dp)
                                    ) {
                                        Text(
                                            text = "تحديث الآن",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = Color.White
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            AppUpdateManager.startupPromptDismissed.value = true
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, if (isUpdateDark) DarkBorder else Color(0xFFCBD5E1)),
                                        modifier = Modifier
                                            .weight(0.9f)
                                            .height(44.dp)
                                    ) {
                                        Text(
                                            text = "لاحقاً",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isUpdateDark) DarkTextSecondary else Color(0xFF64748B)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val activeFullscreenOverlay = FullscreenOverlayHost.content
            if (activeFullscreenOverlay != null) {
                BackHandler(enabled = true) {
                    FullscreenOverlayHost.onBackPressed?.invoke()
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    activeFullscreenOverlay()
                }
            }
            }
        }
    }
}

private fun isRoomCategoryAllowed(context: Context, category: String): Boolean {
    if (AppSettingsManager.isCurrentUserManagerOnly(context)) return true
    val user = com.almahala.netplay.UserManager.getCurrentUser(context)
    if (user != null && (
            user.id.equals("u_ahmed_1986", ignoreCase = true) ||
                user.username.equals("ahmed", ignoreCase = true) ||
                user.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
            )
    ) {
        return true
    }
    return when (category.lowercase()) {
        "youtube" -> user?.allowYoutubeRoom ?: true
        "movies" -> user?.allowMoviesRoom ?: false
        "tv" -> user?.allowTvRoom ?: false
        "m3u" -> user?.allowM3uRoom ?: false
        else -> false
    }
}

@Composable
private fun RoomVisibilityGuard(
    category: String,
    onDenied: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(category) {
        if (!isRoomCategoryAllowed(context, category)) {
            Toast.makeText(context, "هذه الغرفة مخفية عن حسابك من قبل الإدارة", Toast.LENGTH_SHORT).show()
            onDenied()
            return@LaunchedEffect
        }
        CloudflareClient.refreshCurrentUserFlags(context) {
            if (!isRoomCategoryAllowed(context, category)) {
                Toast.makeText(context, "هذه الغرفة مخفية عن حسابك من قبل الإدارة", Toast.LENGTH_SHORT).show()
                onDenied()
            }
        }
    }
}

@Composable
private fun AppLockPinOverlay(
    expectedPin: String,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val tokens = appTokens()
    var entered by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun pressDigit(d: String) {
        if (entered.length >= expectedPin.length) return
        errorMsg = null
        entered += d
        if (entered.length == expectedPin.length) {
            if (entered == expectedPin) {
                AppSettingsManager.vibrate(context, "قصير")
                onUnlocked()
            } else {
                AppSettingsManager.vibrate(context, "طويل")
                errorMsg = "رمز PIN غير صحيح، حاول مرة أخرى"
                entered = ""
            }
        }
    }

    BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BlueGlassHexIconBadge(
                icon = androidx.compose.material.icons.Icons.Default.Lock,
                size = 72.dp
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "التطبيق مقفل",
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = TajawalFontFamily,
                color = tokens.textPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "أدخل رمز الأمان (${expectedPin.length} أرقام) للمتابعة",
                fontSize = 13.sp,
                fontFamily = TajawalFontFamily,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(expectedPin.length) { idx ->
                    val filled = idx < entered.length
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (filled) tokens.primary else tokens.primarySoft)
                    )
                }
            }
            if (errorMsg != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = errorMsg.orEmpty(),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFFDC2626)
                )
            }
            Spacer(modifier = Modifier.height(28.dp))
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("C", "0", "⌫")
            )
            rows.forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    row.forEach { key ->
                        Surface(
                            onClick = {
                                when (key) {
                                    "C" -> { entered = ""; errorMsg = null }
                                    "⌫" -> if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                    else -> pressDigit(key)
                                }
                            },
                            shape = CircleShape,
                            color = tokens.surface,
                            border = BorderStroke(1.dp, tokens.border),
                            shadowElevation = 3.dp,
                            modifier = Modifier.size(66.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = key,
                                    fontSize = if (key == "C" || key == "⌫") 18.sp else 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (key == "C") Color(0xFFDC2626) else tokens.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}