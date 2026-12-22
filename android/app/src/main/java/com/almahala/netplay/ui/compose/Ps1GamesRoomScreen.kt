package com.almahala.netplay.ui.compose

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.File

private enum class Ps1RoomSubTab {
    PLATFORM,
    CONTROL
}

@Composable
fun Ps1GamesRoomScreen(
    roomTitle: String = "غرفة ألعاب PS1",
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isDark = isAppInDarkTheme()
    val tokens = appTokens()
    val scope = rememberCoroutineScope()

    AppSettingsManager.EnforceRoomScreenshotProtection()

    val roomScreenBg = if (isDark) DarkBackground else Color(0xFFF3F7FE)

    var activeSubTab by remember { mutableStateOf(Ps1RoomSubTab.PLATFORM) }
    var isPlayerExpanded by remember { mutableStateOf(false) }
    var isExitConfirmDialogOpen by remember { mutableStateOf(false) }
    var isDownloadCatalogOpen by remember { mutableStateOf(false) }

    val downloadedGames = remember { mutableStateListOf<Ps1GameItem>() }
    val catalogGames = remember { mutableStateListOf<Ps1GameItem>() }
    var isCatalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf("") }

    var selectedGame by remember { mutableStateOf<Ps1GameItem?>(null) }
    var gameToDelete by remember { mutableStateOf<Ps1GameItem?>(null) }

    // Download progress state per gameId
    val downloadProgressMap = remember { mutableStateMapOf<String, Int>() }
    val downloadBytesMap = remember { mutableStateMapOf<String, Pair<Long, Long>>() }
    val activeDownloadCalls = remember { mutableStateMapOf<String, Call>() }

    // Online multiplayer controls state
    var roomNameInput by remember { mutableStateOf("") }
    var roomCodeInput by remember { mutableStateOf("") }
    var roomPassInput by remember { mutableStateOf("") }
    var multiplayerExpanded by remember { mutableStateOf(false) }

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
            catalogGames.clear()
            catalogGames.addAll(games)
            if (!ok && !err.isNullOrBlank()) {
                catalogError = err
                if (showErrorToast) Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        reloadDownloaded()
        val cached = Ps1GamesManager.getCachedCatalog(context)
        if (cached.isNotEmpty()) {
            catalogGames.clear()
            catalogGames.addAll(cached)
        }
        refreshCatalog(showErrorToast = false)
    }

    DisposableEffect(Unit) {
        onDispose {
            activeDownloadCalls.values.forEach { runCatching { it.cancel() } }
            activeDownloadCalls.clear()
        }
    }

    fun launchPs1Activity(action: String, game: Ps1GameItem? = selectedGame, rName: String = "", rCode: String = "", rPass: String = "") {
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                putExtra("ACTION", action)
                if (rName.isNotBlank()) putExtra("ROOM_NAME", rName)
                if (rCode.isNotBlank()) putExtra("ROOM_CODE", rCode)
                if (rPass.isNotBlank()) putExtra("ROOM_PASS", rPass)
                if (game != null && game.localPath.isNotBlank() && File(game.localPath).exists()) {
                    putExtra("ROM_PATH", game.localPath)
                    putExtra("ROM_TITLE", game.title)
                }
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, "تعذر تشغيل محاكي PS1", Toast.LENGTH_SHORT).show()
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

    val localRomPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val (ok, imported) = withContext(Dispatchers.IO) {
                    Ps1GamesManager.importLocalRom(context, uri)
                }
                if (ok && imported != null) {
                    reloadDownloaded()
                    selectedGame = imported
                    Toast.makeText(context, "تمت إضافة «${imported.title}» إلى منصة الألعاب", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "تعذر استيراد ملف اللعبة", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val localBiosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val (ok, msg) = withContext(Dispatchers.IO) {
                    Ps1GamesManager.importLocalBios(context, uri)
                }
                Toast.makeText(
                    context,
                    if (ok) "تم حفظ ملف BIOS: $msg" else msg,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    BackHandler {
        when {
            isDownloadCatalogOpen -> isDownloadCatalogOpen = false
            activeSubTab != Ps1RoomSubTab.PLATFORM -> activeSubTab = Ps1RoomSubTab.PLATFORM
            else -> isExitConfirmDialogOpen = true
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        val playerHeight by animateDpAsState(
            targetValue = if (isPlayerExpanded) 286.dp else 212.dp,
            animationSpec = tween(220),
            label = "ps1_player_height"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(roomScreenBg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. EXACT SAME HEADER AS TV / MOVIES / YOUTUBE ROOMS
                SharedMediaRoomHeader(
                    roomTitle = roomTitle,
                    isDark = isDark,
                    onExitClick = { isExitConfirmDialogOpen = true }
                )
                Spacer(modifier = Modifier.height(4.dp))

                // 2. EXACT SAME ROUNDED 24.dp TOP DISPLAY STAGE
                Ps1GameStageBox(
                    selectedGame = selectedGame,
                    height = playerHeight,
                    isDark = isDark,
                    onPlayClick = {
                        val game = selectedGame
                        if (game != null && game.isDownloaded) {
                            launchPs1Activity("SINGLE", game = game)
                        } else {
                            isDownloadCatalogOpen = true
                        }
                    },
                    onOpenDownloadsClick = {
                        refreshCatalog(showErrorToast = false)
                        isDownloadCatalogOpen = true
                    }
                )

                Spacer(modifier = Modifier.height(7.dp))

                // 3. "تحميل ألعاب" BUTTON POSITIONED DIRECTLY ABOVE "منصة الألعاب"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = {
                            refreshCatalog(showErrorToast = false)
                            isDownloadCatalogOpen = true
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Transparent,
                        shadowElevation = 3.dp,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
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
                                    RoundedCornerShape(16.dp)
                                )
                                .border(0.8.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = "تحميل ألعاب",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "تحميل ألعاب",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                if (catalogGames.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .background(Color.White.copy(alpha = 0.24f), RoundedCornerShape(50))
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "${catalogGames.size}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Spacer matching the second dock column so "تحميل ألعاب" sits cleanly above "منصة الألعاب"
                    Box(modifier = Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 4. EXACT SAME ROUNDED 22.dp DOCK BAR — ONLY "منصة الألعاب" & "تحكم"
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
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f), Alignment.Center) {
                            YouTubeDockIconButton(
                                icon = Icons.Default.SportsEsports,
                                label = "منصة الألعاب",
                                isActive = activeSubTab == Ps1RoomSubTab.PLATFORM,
                                badgeCount = if (downloadedGames.isNotEmpty()) downloadedGames.size else null,
                                isDark = isDark
                            ) { activeSubTab = Ps1RoomSubTab.PLATFORM }
                        }
                        Box(Modifier.weight(1f), Alignment.Center) {
                            YouTubeDockIconButton(
                                icon = Icons.Default.Tune,
                                label = "تحكم",
                                isActive = activeSubTab == Ps1RoomSubTab.CONTROL,
                                isDark = isDark
                            ) { activeSubTab = Ps1RoomSubTab.CONTROL }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 5. TAB CONTENT AREA
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        Ps1RoomSubTab.PLATFORM -> {
                            Ps1DownloadedGamesPanel(
                                games = downloadedGames,
                                selectedGame = selectedGame,
                                isDark = isDark,
                                onSelectGame = { selectedGame = it },
                                onPlayGame = {
                                    selectedGame = it
                                    launchPs1Activity("SINGLE", game = it)
                                },
                                onDeleteGame = { gameToDelete = it },
                                onOpenDownloadCatalog = {
                                    refreshCatalog(showErrorToast = false)
                                    isDownloadCatalogOpen = true
                                }
                            )
                        }

                        Ps1RoomSubTab.CONTROL -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Play & launch control card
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
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(20.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "التحكم في التشغيل والغرفة",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                                )
                                                Text(
                                                    text = selectedGame?.let { "اللعبة المحددة: ${it.title}" } ?: "لم يتم اختيار لعبة بعد",
                                                    fontSize = 11.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Button(
                                            onClick = { launchPs1Activity("SINGLE", game = selectedGame) },
                                            shape = RoundedCornerShape(13.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                            modifier = Modifier.fillMaxWidth().height(44.dp)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (selectedGame != null) "تشغيل فردي الآن" else "فتح محاكي PS1",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { multiplayerExpanded = !multiplayerExpanded },
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, Color(0xFF2563EB).copy(alpha = 0.55f)),
                                                modifier = Modifier.weight(1f).height(42.dp)
                                            ) {
                                                Icon(Icons.Default.Groups, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text("لعب جماعي أونلاين", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFF2563EB), maxLines = 1)
                                            }
                                            OutlinedButton(
                                                onClick = { localRomPicker.launch(arrayOf("*/*")) },
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFCBD5E1)),
                                                modifier = Modifier.weight(1f).height(42.dp)
                                            ) {
                                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = if (isDark) DarkTextPrimary else Color(0xFF334155), modifier = Modifier.size(17.dp))
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text("استيراد من الهاتف", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF334155), maxLines = 1)
                                            }
                                        }

                                        AnimatedVisibility(visible = multiplayerExpanded) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                HorizontalDivider(color = if (isDark) DarkBorder else Color(0xFFE2E8F0))
                                                OutlinedTextField(
                                                    value = roomNameInput,
                                                    onValueChange = { roomNameInput = it },
                                                    label = { Text("اسم غرفة اللعب (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.5.sp) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                OutlinedTextField(
                                                    value = roomCodeInput,
                                                    onValueChange = { roomCodeInput = it.uppercase().trim() },
                                                    label = { Text("كود الغرفة للانضمام", fontFamily = TajawalFontFamily, fontSize = 11.5.sp) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                OutlinedTextField(
                                                    value = roomPassInput,
                                                    onValueChange = { roomPassInput = it },
                                                    label = { Text("كلمة المرور (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.5.sp) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Button(
                                                        onClick = {
                                                            launchPs1Activity(
                                                                action = "CREATE",
                                                                game = selectedGame,
                                                                rName = roomNameInput.trim(),
                                                                rPass = roomPassInput.trim()
                                                            )
                                                        },
                                                        shape = RoundedCornerShape(12.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                                        modifier = Modifier.weight(1f).height(42.dp)
                                                    ) {
                                                        Text("إنشاء غرفة", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                                                    }
                                                    Button(
                                                        onClick = {
                                                            if (roomCodeInput.isBlank()) {
                                                                Toast.makeText(context, "يرجى إدخال كود الغرفة أولاً", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                launchPs1Activity(
                                                                    action = "JOIN",
                                                                    game = selectedGame,
                                                                    rCode = roomCodeInput.trim(),
                                                                    rPass = roomPassInput.trim()
                                                                )
                                                            }
                                                        },
                                                        shape = RoundedCornerShape(12.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                                        modifier = Modifier.weight(1f).height(42.dp)
                                                    ) {
                                                        Text("انضمام بكود", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Display & emulator options card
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
                                        Text(
                                            text = "إعدادات العرض والمحاكي",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                        )
                                        SettingsSwitchRow(
                                            title = "تكبير شاشة العرض",
                                            subtitle = "توسيع إطار معاينة اللعبة في الأعلى",
                                            checked = isPlayerExpanded,
                                            isDark = isDark
                                        ) { isPlayerExpanded = it }

                                        OutlinedButton(
                                            onClick = { localBiosPicker.launch(arrayOf("*/*")) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth().height(42.dp)
                                        ) {
                                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("اختيار ملف BIOS مخصص (اختياري)", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                                        }
                                    }
                                }

                                // Exit room card matching other rooms
                                SharedMediaExitRoomSettingsCard(
                                    isHost = false,
                                    isStealthMode = false,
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

    // NEARLY FULL-SCREEN CATALOG OVERLAY (opened from "تحميل ألعاب" button)
    if (isDownloadCatalogOpen) {
        Ps1CatalogOverlayDialog(
            games = catalogGames,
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
                selectedGame = localMatch
                activeSubTab = Ps1RoomSubTab.PLATFORM
                launchPs1Activity("SINGLE", game = localMatch)
            },
            onDeleteDownloaded = { game ->
                gameToDelete = game
            },
            onDismiss = { isDownloadCatalogOpen = false }
        )
    }

    if (isExitConfirmDialogOpen) {
        SharedMediaExitConfirmDialog(
            onDismiss = { isExitConfirmDialogOpen = false },
            onConfirmExit = {
                isExitConfirmDialogOpen = false
                onBack()
            }
        )
    }

    gameToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { gameToDelete = null },
            title = { Text("حذف اللعبة المحملة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
            text = { Text("هل تريد حذف «${target.title}» من جهازك لتوفير المساحة؟", fontFamily = TajawalFontFamily) },
            confirmButton = {
                TextButton(onClick = {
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
private fun Ps1GameStageBox(
    selectedGame: Ps1GameItem?,
    height: androidx.compose.ui.unit.Dp,
    isDark: Boolean,
    onPlayClick: () -> Unit,
    onOpenDownloadsClick: () -> Unit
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
        if (selectedGame != null) {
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
                                Color.Black.copy(alpha = 0.25f),
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.85f)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF2563EB)
                    ) {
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
        } else {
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
                    text = "اضغط على زر «تحميل ألعاب» لإضافة ألعابك، ثم اخترها من «منصة الألعاب»",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF94A3B8),
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onOpenDownloadsClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تصفح الألعاب المتاحة", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                }
            }
        }
    }
}

@Composable
private fun Ps1DownloadedGamesPanel(
    games: List<Ps1GameItem>,
    selectedGame: Ps1GameItem?,
    isDark: Boolean,
    onSelectGame: (Ps1GameItem) -> Unit,
    onPlayGame: (Ps1GameItem) -> Unit,
    onDeleteGame: (Ps1GameItem) -> Unit,
    onOpenDownloadCatalog: () -> Unit
) {
    if (games.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isDark) DarkSurface else Color.White,
                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(28.dp))
                    }
                    Text(
                        text = "لا توجد ألعاب محملة حالياً",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                    )
                    Text(
                        text = "اضغط على «تحميل ألعاب» لتحميل الألعاب التي تمت إضافتها عبر تطبيق الأدمن.",
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onOpenDownloadCatalog,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تحميل ألعاب الآن", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 14.dp)
    ) {
        items(games, key = { it.id }) { game ->
            val isSelected = selectedGame?.id == game.id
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
                    width = if (isSelected) 1.8.dp else 1.dp,
                    color = if (isSelected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))
                ),
                shadowElevation = if (isSelected) 4.dp else 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(112.dp)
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
                            Icon(
                                imageVector = Icons.Default.SportsEsports,
                                contentDescription = null,
                                tint = Color(0xFF60A5FA),
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.58f))
                                .clickable { onDeleteGame(game) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFFCA5A5), modifier = Modifier.size(15.dp))
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF2563EB).copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "تشغيل", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = game.title,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (isSelected) (if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = Ps1GamesManager.formatFileSize(game.fileSize),
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextSecondary else Color(0xFF64748B),
                            maxLines = 1
                        )
                    }
                }
            }
        }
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

    val categories = remember(games.toList()) {
        listOf("الكل") + games.map { it.category }.filter { it.isNotBlank() }.distinct()
    }

    val filtered = remember(games.toList(), searchQuery, selectedCategory) {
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
                    // Header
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
                                Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                            Column {
                                Text(
                                    text = "متجر تحميل ألعاب PS1",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                                )
                                Text(
                                    text = "الألعاب المضافة عبر لوحة الأدمن (${games.size})",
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

                    // Categories row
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

                    // Catalog list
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
                                                        .size(width = 86.dp, height = 74.dp)
                                                        .clip(RoundedCornerShape(13.dp))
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
