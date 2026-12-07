package com.almahala.netplay.ui.compose

import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.network.CloudflareClient

data class ParsedM3uChannel(
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String = "",
    val groupTitle: String = "عام"
)

private fun parseM3uContent(raw: String): List<ParsedM3uChannel> {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val result = mutableListOf<ParsedM3uChannel>()
    var pendingName = ""
    var pendingLogo = ""
    var pendingGroup = "عام"
    var index = 0

    for (line in lines) {
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            val commaIdx = line.lastIndexOf(',')
            pendingName = if (commaIdx != -1 && commaIdx + 1 < line.length) {
                line.substring(commaIdx + 1).trim()
            } else {
                ""
            }
            val logoMatch = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
            pendingLogo = logoMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val groupMatch = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
            pendingGroup = groupMatch?.groupValues?.getOrNull(1)?.trim()?.ifBlank { "عام" } ?: "عام"
        } else if (!line.startsWith("#")) {
            if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                index++
                val cleanName = pendingName.ifBlank {
                    line.substringAfterLast('/').substringBefore('?').ifBlank { "قناة $index" }
                }
                result.add(
                    ParsedM3uChannel(
                        id = "ch_$index",
                        name = cleanName,
                        streamUrl = line,
                        logoUrl = pendingLogo,
                        groupTitle = pendingGroup
                    )
                )
            }
            pendingName = ""
            pendingLogo = ""
            pendingGroup = "عام"
        }
    }
    return result
}

private fun escapeJsString(str: String): String {
    return str.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\"", "\\\"")
        .replace("\n", "")
        .replace("\r", "")
}

@Composable
fun M3uRoomScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isAdmin = remember { AppSettingsManager.isCurrentUserAdminOrManager(context) }

    LaunchedEffect(isAdmin) {
        if (!isAdmin) {
            Toast.makeText(context, "غرفة M3U مخصصة لمدير التطبيق فقط", Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    if (!isAdmin) return

    val isDark = isAppInDarkTheme()
    val screenBg = getAppScreenBackground()
    val surfaceBg = if (isDark) DarkSurface else Color.White
    val subtleBg = if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)
    val inputBg = if (isDark) DarkBg else Color(0xFFF4F7FB)
    val borderColor = if (isDark) DarkBorder else Color(0xFFE2E8F0)
    val primaryBlue = if (isDark) DarkPrimaryBlue else PrimaryBlue
    val primarySoft = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.35f) else Color(0xFFEFF6FF)
    val textPrimary = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val textSecondary = if (isDark) DarkTextSecondary else Color(0xFF64748B)

    var selectedTab by remember { mutableStateOf(0) } // 0 = Channels & Input, 1 = Saved Playlists
    var playlistTitleInput by remember { mutableStateOf("") }
    var m3uUrlInput by remember { mutableStateOf("") }
    var m3uRawInput by remember { mutableStateOf("") }
    var channelSearchQuery by remember { mutableStateOf("") }

    var isLoadingRemote by remember { mutableStateOf(false) }
    var isSavingPlaylist by remember { mutableStateOf(false) }
    var isLoadingPlaylists by remember { mutableStateOf(false) }

    val savedPlaylists = remember { mutableStateListOf<CloudflareClient.AdminM3uPlaylistItem>() }
    val parsedChannels = remember { mutableStateListOf<ParsedM3uChannel>() }
    var activeChannel by remember { mutableStateOf<ParsedM3uChannel?>(null) }
    var isPlayerFullscreen by remember { mutableStateOf(false) }
    var isPlayerMuted by remember { mutableStateOf(false) }
    var isPlayerPaused by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun refreshSavedPlaylists() {
        isLoadingPlaylists = true
        CloudflareClient.fetchAdminM3uPlaylists(context) { list ->
            isLoadingPlaylists = false
            savedPlaylists.clear()
            savedPlaylists.addAll(list)
            if (parsedChannels.isEmpty() && list.isNotEmpty()) {
                val first = list.first()
                val channels = if (first.content.isNotBlank()) {
                    parseM3uContent(first.content)
                } else if (first.url.isNotBlank()) {
                    listOf(ParsedM3uChannel("ch_1", first.name, first.url))
                } else {
                    emptyList()
                }
                if (channels.isNotEmpty()) {
                    parsedChannels.addAll(channels)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshSavedPlaylists()
    }

    LaunchedEffect(activeChannel?.streamUrl) {
        val url = activeChannel?.streamUrl.orEmpty()
        if (url.isNotBlank()) {
            isPlayerPaused = false
            val escaped = escapeJsString(url)
            webViewRef?.post {
                webViewRef?.evaluateJavascript("if (window.loadM3uStream) { loadM3uStream('$escaped'); }", null)
            }
        }
    }

    fun playParsedChannels(channels: List<ParsedM3uChannel>, autoPlayFirst: Boolean = true) {
        parsedChannels.clear()
        parsedChannels.addAll(channels)
        if (autoPlayFirst && channels.isNotEmpty()) {
            activeChannel = channels.first()
        }
    }

    fun loadAndParseFromInput() {
        val url = m3uUrlInput.trim()
        val raw = m3uRawInput.trim()

        if (raw.isNotBlank()) {
            val list = parseM3uContent(raw)
            if (list.isEmpty()) {
                Toast.makeText(context, "لم يتم العثور على روابط قنوات صالحة داخل النص", Toast.LENGTH_SHORT).show()
            } else {
                playParsedChannels(list)
                Toast.makeText(context, "تم تحليل ${list.size} قناة بنجاح", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (url.isBlank()) {
            Toast.makeText(context, "أدخل رابط M3U / M3U8 أو ألصق محتوى القائمة", Toast.LENGTH_SHORT).show()
            return
        }

        if (url.contains(".m3u8", ignoreCase = true) || url.endsWith(".mp4", ignoreCase = true) || url.endsWith(".ts", ignoreCase = true)) {
            val single = ParsedM3uChannel(
                id = "direct_${System.currentTimeMillis()}",
                name = playlistTitleInput.trim().ifBlank { "بث مباشر M3U8" },
                streamUrl = url,
                groupTitle = "بث مباشر"
            )
            playParsedChannels(listOf(single))
            return
        }

        isLoadingRemote = true
        CloudflareClient.fetchAdminM3uRemoteContent(context, url) { ok, content ->
            isLoadingRemote = false
            if (ok && content.isNotBlank()) {
                m3uRawInput = content
                val list = parseM3uContent(content)
                if (list.isNotEmpty()) {
                    playParsedChannels(list)
                    Toast.makeText(context, "تم تحميل ${list.size} قناة من الرابط", Toast.LENGTH_SHORT).show()
                } else {
                    val fallback = ParsedM3uChannel("direct_1", playlistTitleInput.trim().ifBlank { "قناة مباشرة" }, url)
                    playParsedChannels(listOf(fallback))
                }
            } else {
                Toast.makeText(context, content.ifBlank { "تعذر جلب ملف M3U من الرابط" }, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val filteredChannels = remember(channelSearchQuery, parsedChannels.toList()) {
        val q = channelSearchQuery.trim()
        if (q.isEmpty()) parsedChannels.toList()
        else parsedChannels.filter {
            it.name.contains(q, ignoreCase = true) || it.groupTitle.contains(q, ignoreCase = true)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg),
            containerColor = screenBg,
            topBar = {
                if (!isPlayerFullscreen) {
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
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                onClick = onBack,
                                shape = CircleShape,
                                color = subtleBg,
                                border = BorderStroke(1.dp, borderColor),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowForward,
                                        contentDescription = "رجوع",
                                        tint = primaryBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "غرفة M3U الخاصة بالمدير",
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "تشغيل قوائم IPTV وروابط البث المباشر (إدارة فقط)",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = primarySoft,
                                border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.25f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AdminPanelSettings,
                                        contentDescription = null,
                                        tint = primaryBlue,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "أدمن",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = primaryBlue
                                    )
                                }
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
            ) {
                // 1. LIVE HLS / M3U VIDEO PLAYER
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isPlayerFullscreen) Modifier.fillMaxSize()
                            else Modifier
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .height(210.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                        .background(Color.Black)
                ) {
                    val initialStream = remember { activeChannel?.streamUrl.orEmpty() }
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                setBackgroundColor(android.graphics.Color.BLACK)
                                CookieManager.getInstance().setAcceptCookie(true)
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    mediaPlaybackRequiresUserGesture = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    userAgentString = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
                                }
                                webChromeClient = WebChromeClient()
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                                }
                                val html = """
                                    <!DOCTYPE html>
                                    <html>
                                    <head>
                                      <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
                                      <style>
                                        html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
                                        video{width:100%;height:100%;object-fit:contain;background:#000;}
                                      </style>
                                    </head>
                                    <body>
                                      <video id="m3u-video" playsinline autoplay controls webkit-playsinline></video>
                                      <script src="https://cdn.jsdelivr.net/npm/hls.js@latest"></script>
                                      <script>
                                        var v = document.getElementById('m3u-video');
                                        var hls = null;
                                        window.loadM3uStream = function(url) {
                                          if (!url) return;
                                          try {
                                            if (hls) { hls.destroy(); hls = null; }
                                            if (url.toLowerCase().indexOf('.m3u8') !== -1 && typeof Hls !== 'undefined' && Hls.isSupported()) {
                                              hls = new Hls({ enableWorker: true, lowLatencyMode: true });
                                              hls.loadSource(url);
                                              hls.attachMedia(v);
                                              hls.on(Hls.Events.MANIFEST_PARSED, function() { v.play().catch(function(){}); });
                                            } else {
                                              v.src = url;
                                              v.load();
                                              v.play().catch(function(){});
                                            }
                                          } catch(e) {}
                                        };
                                        window.toggleM3uMute = function(muted) {
                                          try { v.muted = muted; } catch(e) {}
                                        };
                                        window.toggleM3uPlayPause = function(paused) {
                                          try { if (paused) v.pause(); else v.play().catch(function(){}); } catch(e) {}
                                        };
                                        var initUrl = '${escapeJsString(initialStream)}';
                                        if (initUrl) loadM3uStream(initUrl);
                                      </script>
                                    </body>
                                    </html>
                                """.trimIndent()
                                loadDataWithBaseURL("https://player.almahala.app", html, "text/html", "UTF-8", null)
                                webViewRef = this
                            }
                        },
                        onRelease = { view ->
                            runCatching { view.destroy() }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (activeChannel == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                                    )
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.LiveTv,
                                contentDescription = null,
                                tint = Color(0xFF60A5FA),
                                modifier = Modifier.size(38.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "اختر قناة أو أضف رابط M3U للتشغيل المباشر",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Overlay player compact action controls
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (activeChannel != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = activeChannel?.name.orEmpty(),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = 170.dp)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                onClick = {
                                    isPlayerPaused = !isPlayerPaused
                                    webViewRef?.evaluateJavascript("if (window.toggleM3uPlayPause) toggleM3uPlayPause($isPlayerPaused);", null)
                                },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlayerPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    isPlayerMuted = !isPlayerMuted
                                    webViewRef?.evaluateJavascript("if (window.toggleM3uMute) toggleM3uMute($isPlayerMuted);", null)
                                },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlayerMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = { isPlayerFullscreen = !isPlayerFullscreen },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.65f),
                            modifier = Modifier.size(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlayerFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = "تكبير",
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                if (!isPlayerFullscreen) {
                    // 2. COMPACT SEGMENTED TABS
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("القنوات وإضافة M3U", "القوائم المحفوظة (${savedPlaylists.size})").forEachIndexed { idx, label ->
                            val selected = selectedTab == idx
                            Surface(
                                onClick = { selectedTab = idx },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) primaryBlue else surfaceBg,
                                border = BorderStroke(1.dp, if (selected) primaryBlue else borderColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (selected) Color.White else textPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (selectedTab == 0) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Input & Parse Card
                            item {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = surfaceBg,
                                    border = BorderStroke(1.dp, borderColor),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = playlistTitleInput,
                                            onValueChange = { playlistTitleInput = it },
                                            placeholder = {
                                                Text("اسم القائمة (مثال: قنوات رياضية)", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                            },
                                            singleLine = true,
                                            shape = RoundedCornerShape(11.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = textPrimary,
                                                unfocusedTextColor = textPrimary,
                                                focusedBorderColor = primaryBlue,
                                                unfocusedBorderColor = borderColor,
                                                focusedContainerColor = inputBg,
                                                unfocusedContainerColor = inputBg
                                            )
                                        )

                                        OutlinedTextField(
                                            value = m3uUrlInput,
                                            onValueChange = { m3uUrlInput = it },
                                            placeholder = {
                                                Text("رابط ملف M3U أو رابط بث مباشر M3U8", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                            },
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = {
                                                        runCatching {
                                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                                            if (clip.isNotBlank()) m3uUrlInput = clip.trim()
                                                        }
                                                    },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(Icons.Default.ContentPaste, contentDescription = "لصق", tint = primaryBlue, modifier = Modifier.size(16.dp))
                                                }
                                            },
                                            singleLine = true,
                                            shape = RoundedCornerShape(11.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = textPrimary,
                                                unfocusedTextColor = textPrimary,
                                                focusedBorderColor = primaryBlue,
                                                unfocusedBorderColor = borderColor,
                                                focusedContainerColor = inputBg,
                                                unfocusedContainerColor = inputBg
                                            )
                                        )

                                        OutlinedTextField(
                                            value = m3uRawInput,
                                            onValueChange = { m3uRawInput = it },
                                            placeholder = {
                                                Text("أو ألصق نص #EXTM3U الكامل هنا...", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                            },
                                            minLines = 2,
                                            maxLines = 4,
                                            shape = RoundedCornerShape(11.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = textPrimary,
                                                unfocusedTextColor = textPrimary,
                                                focusedBorderColor = primaryBlue,
                                                unfocusedBorderColor = borderColor,
                                                focusedContainerColor = inputBg,
                                                unfocusedContainerColor = inputBg
                                            )
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = { loadAndParseFromInput() },
                                                enabled = !isLoadingRemote,
                                                shape = RoundedCornerShape(11.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = primaryBlue),
                                                contentPadding = PaddingValues(horizontal = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(38.dp)
                                            ) {
                                                if (isLoadingRemote) {
                                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                                } else {
                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("تشغيل القنوات", fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }

                                            OutlinedButton(
                                                onClick = {
                                                    val raw = m3uRawInput.trim()
                                                    val url = m3uUrlInput.trim()
                                                    if (raw.isBlank() && url.isBlank()) {
                                                        Toast.makeText(context, "أضف رابطاً أو نص M3U للحفظ", Toast.LENGTH_SHORT).show()
                                                        return@OutlinedButton
                                                    }
                                                    isSavingPlaylist = true
                                                    val title = playlistTitleInput.trim().ifBlank { "قائمة M3U" }
                                                    val count = if (raw.isNotBlank()) parseM3uContent(raw).size else if (url.isNotBlank()) 1 else 0
                                                    CloudflareClient.saveAdminM3uPlaylist(
                                                        context = context,
                                                        name = title,
                                                        url = url,
                                                        content = raw,
                                                        channelCount = count
                                                    ) { ok, item ->
                                                        isSavingPlaylist = false
                                                        if (ok && item != null) {
                                                            savedPlaylists.add(0, item)
                                                            Toast.makeText(context, "تم حفظ القائمة في السيرفر", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            Toast.makeText(context, "فشل حفظ القائمة", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                enabled = !isSavingPlaylist,
                                                shape = RoundedCornerShape(11.dp),
                                                border = BorderStroke(1.dp, primaryBlue.copy(alpha = 0.4f)),
                                                colors = ButtonDefaults.outlinedButtonColors(containerColor = primarySoft, contentColor = primaryBlue),
                                                contentPadding = PaddingValues(horizontal = 10.dp),
                                                modifier = Modifier
                                                    .weight(0.85f)
                                                    .height(38.dp)
                                            ) {
                                                if (isSavingPlaylist) {
                                                    CircularProgressIndicator(color = primaryBlue, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                                                } else {
                                                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("حفظ", fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (parsedChannels.isNotEmpty()) {
                                item {
                                    OutlinedTextField(
                                        value = channelSearchQuery,
                                        onValueChange = { channelSearchQuery = it },
                                        placeholder = {
                                            Text("ابحث داخل ${parsedChannels.size} قناة...", fontFamily = TajawalFontFamily, fontSize = 12.sp, color = textSecondary)
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Default.Search, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(18.dp))
                                        },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = textPrimary,
                                            unfocusedTextColor = textPrimary,
                                            focusedBorderColor = primaryBlue,
                                            unfocusedBorderColor = borderColor,
                                            focusedContainerColor = surfaceBg,
                                            unfocusedContainerColor = surfaceBg
                                        )
                                    )
                                }

                                items(filteredChannels, key = { "${it.id}_${it.streamUrl}" }) { ch ->
                                    val isCurrent = activeChannel?.streamUrl == ch.streamUrl
                                    Surface(
                                        onClick = { activeChannel = ch },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isCurrent) primarySoft else surfaceBg,
                                        border = BorderStroke(1.dp, if (isCurrent) primaryBlue else borderColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background(subtleBg),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (ch.logoUrl.isNotBlank()) {
                                                    AsyncImage(
                                                        model = ch.logoUrl,
                                                        contentDescription = ch.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(Icons.Default.Tv, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(19.dp))
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = ch.name,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isCurrent) primaryBlue else textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = ch.groupTitle,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textSecondary,
                                                    maxLines = 1
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isCurrent) primaryBlue else subtleBg
                                            ) {
                                                Icon(
                                                    imageVector = if (isCurrent) Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                                                    contentDescription = "تشغيل",
                                                    tint = if (isCurrent) Color.White else primaryBlue,
                                                    modifier = Modifier
                                                        .padding(6.dp)
                                                        .size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Saved Playlists Tab
                        if (isLoadingPlaylists) {
                            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = primaryBlue)
                            }
                        } else if (savedPlaylists.isEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "لا توجد قوائم M3U محفوظة بعد",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 13.sp,
                                    color = textSecondary
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(savedPlaylists, key = { it.id }) { pl ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = surfaceBg,
                                        border = BorderStroke(1.dp, borderColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(primarySoft),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = primaryBlue, modifier = Modifier.size(22.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = pl.name,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = pl.url.ifBlank { "قائمة نصية محفوظة" },
                                                    fontSize = 10.5.sp,
                                                    color = textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                onClick = {
                                                    playlistTitleInput = pl.name
                                                    m3uUrlInput = pl.url
                                                    m3uRawInput = pl.content
                                                    selectedTab = 0
                                                    loadAndParseFromInput()
                                                },
                                                shape = RoundedCornerShape(9.dp),
                                                color = primaryBlue,
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 10.dp)
                                                ) {
                                                    Text("فتح", fontFamily = TajawalFontFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    CloudflareClient.deleteAdminM3uPlaylist(context, pl.id) { ok ->
                                                        if (ok) {
                                                            savedPlaylists.removeAll { it.id == pl.id }
                                                            Toast.makeText(context, "تم حذف القائمة", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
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
