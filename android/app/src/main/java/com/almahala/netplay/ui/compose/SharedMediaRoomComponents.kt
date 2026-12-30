package com.almahala.netplay.ui.compose

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.R
import com.almahala.netplay.model.FriendItem
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.RealVoipEngine
import com.almahala.netplay.network.ZegoCallManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun escapeStreamJs(str: String): String =
    str.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\"", "\\\"")
        .replace("\n", "")
        .replace("\r", "")

internal fun formatStreamTime(seconds: Float): String {
    val totalSec = seconds.toInt().coerceAtLeast(0)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) String.format("%02d:%02d:%02d", hrs, mins, secs)
    else String.format("%02d:%02d", mins, secs)
}

@Composable
internal fun SharedMediaRoomHeader(
    roomTitle: String,
    isDark: Boolean,
    onExitClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = roomTitle,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )

        Surface(
            onClick = onExitClick,
            shape = RoundedCornerShape(12.dp),
            color = if (isDark) DarkSurface else Color(0xFFEEF5FF),
            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
            modifier = Modifier.height(30.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Logout,
                    contentDescription = "خروج من الغرفة",
                    tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                    modifier = Modifier.size(13.5.dp)
                )
                Text(
                    text = "خروج",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E3A8A)
                )
            }
        }
    }
}

@Composable
internal fun SharedMediaStreamPlayerBox(
    roomId: String,
    playerHeight: Dp,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector,
    emptyTitle: String,
    emptySubtitle: String,
    loadingLabel: String,
    hasPlaybackPermission: Boolean,
    isWebViewMounted: Boolean,
    isRoomDisposed: Boolean,
    isDark: Boolean,
    webViewRefHolder: AtomicReference<WebView?>,
    textureViewRefHolder: AtomicReference<TextureView?>,
    enableSubtitles: Boolean = false,
    onSubtitleButtonClick: (() -> Unit)? = null,
    isFullscreen: Boolean = false
) {
    val context = LocalContext.current
    val currentStreamUrl = MediaStreamPlaybackHolder.currentStreamUrl
    val currentMediaTitle = MediaStreamPlaybackHolder.currentMediaTitle
    val useWebViewFallback = MediaStreamPlaybackHolder.useWebViewFallback
    val isResolvingStream = MediaStreamPlaybackHolder.isResolvingStream
    val isMediaPrepared = MediaStreamPlaybackHolder.isMediaPrepared
    val webViewCrashFallback = MediaStreamPlaybackHolder.webViewCrashFallback
    val playbackErrorText = MediaStreamPlaybackHolder.playbackErrorText
    val useCloudProxy = MediaStreamPlaybackHolder.useCloudProxy

    fun updateAspect(tv: TextureView, vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0 || tv.width <= 0 || tv.height <= 0) return
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        val vAspect = vw.toFloat() / vh.toFloat()
        val sAspect = viewW / viewH
        val sx = if (vAspect > sAspect) 1f else vAspect / sAspect
        val sy = if (vAspect > sAspect) sAspect / vAspect else 1f
        val matrix = Matrix()
        matrix.setScale(sx, sy, viewW / 2f, viewHeightOrZero(viewH) / 2f)
        tv.setTransform(matrix)
    }

    var lastLoadedWebStreamUrl by remember(roomId) { mutableStateOf("") }

    DisplayEnhancementEffect()
    val clarityNow = DisplayEnhancementPrefs.clarityState

    val boxModifier = if (isFullscreen) {
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .displayClarityFilter(clarityNow)
    } else {
        Modifier
            .fillMaxWidth()
            .height(playerHeight)
            .clip(RoundedCornerShape(24.dp))
            .background(Color.Black)
            .border(1.5.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE), RoundedCornerShape(24.dp))
            .displayClarityFilter(clarityNow)
    }

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center
    ) {
        if (currentStreamUrl.isBlank()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E293B)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(emptyIcon, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(26.dp))
                }
                Text(emptyTitle, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White, textAlign = TextAlign.Center)
                Text(emptySubtitle, fontSize = 11.5.sp, fontFamily = TajawalFontFamily, color = Color(0xFF94A3B8), textAlign = TextAlign.Center)
            }
        } else if (webViewCrashFallback) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
                Text("توقف مشغل الفيديو مؤقتاً", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                Button(
                    onClick = {
                        MediaStreamPlaybackHolder.webViewCrashFallback = false
                        MediaStreamPlaybackHolder.selectAndLoadStream(context, roomId, currentStreamUrl, currentMediaTitle, forceReload = true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("إعادة تشغيل المشغل", fontFamily = TajawalFontFamily, color = Color.White) }
            }
        } else if (!useWebViewFallback) {
            LaunchedEffect(useWebViewFallback) {
                lastLoadedWebStreamUrl = ""
            }
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            textureViewRefHolder.set(this)
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    MediaStreamPlaybackHolder.onSurfaceTextureAvailable(this@apply, st)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                    MediaStreamPlaybackHolder.onSurfaceTextureSizeChanged(this@apply)
                                }
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    return MediaStreamPlaybackHolder.onSurfaceTextureDestroyed(st)
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                            }
                            MediaStreamPlaybackHolder.attachTextureView(this)
                        }
                    },
                    update = { tv ->
                        textureViewRefHolder.set(tv)
                        MediaStreamPlaybackHolder.attachTextureView(tv)
                    },
                    onRelease = { tv ->
                        textureViewRefHolder.compareAndSet(tv, null)
                        MediaStreamPlaybackHolder.detachTextureView(tv)
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (playbackErrorText != null) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(playbackErrorText, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White, textAlign = TextAlign.Center)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                MediaStreamPlaybackHolder.selectAndLoadStream(
                                    context, roomId, currentStreamUrl, currentMediaTitle,
                                    forceProxy = !useCloudProxy, forceReload = true
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (useCloudProxy) "تجربة البث المباشر" else "تشغيل عبر بروكسي السحابة", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = Color.White)
                        }
                    }
                } else if (isResolvingStream || !isMediaPrepared) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(color = Color(0xFF3B82F6), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                            Text(loadingLabel, fontSize = 11.5.sp, fontFamily = TajawalFontFamily, color = Color.White.copy(alpha = 0.85f))
                        }
                    }
                }
            }
        } else if (!isWebViewMounted) {
            CircularProgressIndicator(color = Color(0xFF3B82F6), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
        } else {
            val effectivePlayUrl = MediaStreamPlaybackHolder.currentEffectiveUrl.ifBlank { currentStreamUrl }
            val workerOrigin = remember { CloudflareClient.getBaseUrl(context).trimEnd('/') }
            fun configureAndAttachStreamWebView(container: FrameLayout, ctx: Context) {
                try {
                    val wv = MediaStreamPlaybackHolder.getOrCreateRetainedWebView(ctx) { newWv ->
                        newWv.apply {
                            CookieManager.getInstance().setAcceptCookie(true)
                            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun getDefaultVideoPoster(): Bitmap {
                                    return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                                        eraseColor(AndroidColor.TRANSPARENT)
                                    }
                                }
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request == null) return
                                    val res = request.resources ?: emptyArray()
                                    val needsAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                    val needsVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                                    val hasAudio = !needsAudio || ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    val hasVideo = !needsVideo || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                    if (hasAudio && hasVideo) request.grant(res) else request.deny()
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                    if (view != null) webViewRefHolder.compareAndSet(view, null)
                                    MediaStreamPlaybackHolder.webViewCrashFallback = true
                                    return true
                                }
                            }
                            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun reportTime(curr: Float, dur: Float) {
                                        mainHandler.post { MediaStreamPlaybackHolder.updateWebViewReportedTime(curr, dur) }
                                    }
                                },
                                "AndroidBridge"
                            )
                            lastLoadedWebStreamUrl = effectivePlayUrl
                            val escUrl = escapeStreamJs(effectivePlayUrl)
                            val html = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"><style>html,body{margin:0;padding:0;width:100%;height:100%;background:transparent;overflow:hidden}video{width:100%;height:100%;object-fit:contain;background:transparent}</style></head><body><video id="v" playsinline autoplay controls></video><script src="https://cdn.jsdelivr.net/npm/hls.js@latest"></script><script>var v=document.getElementById('v'),hls=null;function loadStream(u){if(!u)return;try{if(hls){hls.destroy();hls=null;}if(u.toLowerCase().indexOf('m3u8')>=0&&typeof Hls!=='undefined'&&Hls.isSupported()){hls=new Hls();hls.loadSource(u);hls.attachMedia(v);hls.on(Hls.Events.MANIFEST_PARSED,function(){v.play().catch(function(){});});}else{v.src=u;v.load();v.play().catch(function(){});}}catch(e){}}window.playVideo=function(){try{v.play().catch(function(){});}catch(e){}};window.pauseVideo=function(){try{v.pause();}catch(e){}};window.seekTo=function(s){try{if(isFinite(s))v.currentTime=s;}catch(e){}};window.setPlayerVolume=function(p){try{v.volume=Math.max(0,Math.min(1,p/100));v.muted=(p<=0);}catch(e){}};setInterval(function(){if(v&&v.duration>0&&isFinite(v.duration)&&window.AndroidBridge&&window.AndroidBridge.reportTime)window.AndroidBridge.reportTime(v.currentTime||0,v.duration);},400);loadStream('$escUrl');</script></body></html>"""
                            loadDataWithBaseURL(workerOrigin, html, "text/html", "UTF-8", null)
                        }
                    }
                    webViewRefHolder.set(wv)
                    container.removeAllViews()
                    container.addView(wv)
                } catch (_: Throwable) {}
            }
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        configureAndAttachStreamWebView(this, ctx)
                    }
                },
                update = { container ->
                    if (!isRoomDisposed) {
                        val child = container.getChildAt(0) as? WebView
                        if (child == null || child.tag == "wv_destroyed") {
                            configureAndAttachStreamWebView(container, container.context)
                        } else {
                            webViewRefHolder.set(child)
                            try {
                                child.onResume()
                                child.resumeTimers()
                            } catch (_: Throwable) {}
                            if (effectivePlayUrl.isNotBlank() && lastLoadedWebStreamUrl != effectivePlayUrl) {
                                lastLoadedWebStreamUrl = effectivePlayUrl
                                MediaStreamPlaybackHolder.evaluateJsInRetainedWebView(
                                    "if (typeof loadStream === 'function') { loadStream('${escapeStreamJs(effectivePlayUrl)}'); }"
                                )
                            }
                        }
                    }
                },
                onRelease = { container ->
                    val wv = container.getChildAt(0) as? WebView
                    if (wv != null) {
                        webViewRefHolder.compareAndSet(wv, null)
                        MediaStreamPlaybackHolder.detachRetainedWebView(wv)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!hasPlaybackPermission && currentStreamUrl.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        Toast.makeText(context, "المشاهدة متزامنة — التحكم بالفيديو لصاحب الغرفة أو من لديه الإذن 🔒", Toast.LENGTH_SHORT).show()
                    }
            )
        }

        if (enableSubtitles && currentStreamUrl.isNotBlank()) {
            M3uVideoSubtitleOverlay()
        }
    }
}

@Composable
internal fun SharedMediaChatPanel(
    messages: List<YouTubeChatMessage>,
    chatListState: LazyListState,
    chatInputText: String,
    onChatInputChange: (String) -> Unit,
    isCompactChatTyping: Boolean,
    isStealthMode: Boolean,
    isChatMuted: Boolean,
    isRecordingAudioNote: Boolean,
    audioRecordSeconds: Int,
    isSendingImage: Boolean,
    isSendingAudioNote: Boolean,
    isIntercomTalking: Boolean,
    isDark: Boolean,
    onSendText: (String) -> Unit,
    onSendEmoji: (String) -> Unit,
    onPickImage: () -> Unit,
    onStartAudioNote: () -> Unit,
    onStopAudioNote: (Boolean) -> Unit,
    onToggleIntercom: () -> Unit
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = chatListState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(messages.distinctBy { it.id }, key = { it.id }) { msg ->
                if (msg.sender == "النظام") {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isDark) Color(0xFF131B2E) else Color(0xFFEEF5FF),
                            border = BorderStroke(0.75.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE))
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.Info, contentDescription = null, tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB), modifier = Modifier.size(10.dp))
                                Text(msg.text, fontSize = 9.5.sp, lineHeight = 12.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextSecondary else Color(0xFF1E3A8A), style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 1.dp),
                        horizontalArrangement = if (msg.isMe) Arrangement.Start else Arrangement.End
                    ) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = if (msg.isMe) 10.dp else 2.dp, bottomEnd = if (msg.isMe) 2.dp else 10.dp),
                            color = if (msg.isMe) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                            border = BorderStroke(0.75.dp, if (msg.isMe) (if (msg.imageUrl != null) Color(0xFF60A5FA).copy(alpha = 0.35f) else Color(0xFF1D4ED8)) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))),
                            modifier = Modifier.widthIn(max = 250.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = if (msg.imageUrl != null) 2.dp else 6.dp, vertical = 2.dp)) {
                                if (!msg.isMe) {
                                    Text(msg.sender, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, color = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB), fontFamily = TajawalFontFamily, style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)), modifier = if (msg.imageUrl != null) Modifier.padding(horizontal = 3.dp, vertical = 1.dp) else Modifier)
                                }
                                if (msg.imageUrl != null) {
                                    AsyncImage(model = msg.imageUrl, contentDescription = "صورة", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).clip(RoundedCornerShape(8.dp)))
                                    Text(msg.time, fontSize = 7.5.sp, lineHeight = 9.sp, fontFamily = TajawalFontFamily, color = if (msg.isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)), style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)), modifier = Modifier.align(if (msg.isMe) Alignment.Start else Alignment.End).padding(horizontal = 3.dp, vertical = 1.dp))
                                } else if (!msg.audioUrl.isNullOrBlank()) {
                                    YouTubeRoomVoiceBubble(audioUrl = msg.audioUrl, durationSec = msg.audioDurationSec, isMe = msg.isMe, timeStr = msg.time, isDark = isDark)
                                } else {
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(msg.text, fontSize = 11.sp, lineHeight = 13.5.sp, fontFamily = TajawalFontFamily, color = if (msg.isMe) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)), style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)), modifier = Modifier.weight(1f, fill = false))
                                        Text(msg.time, fontSize = 7.5.sp, lineHeight = 9.sp, fontFamily = TajawalFontFamily, color = if (msg.isMe) Color(0xCCFFFFFF) else (if (isDark) DarkTextSecondary else Color(0xFF94A3B8)), style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = !isCompactChatTyping) {
            val quickReactions = listOf("❤️", "😂", "🔥", "👏", "😮", "👍")
            LazyRow(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(quickReactions) { emoji ->
                    Surface(
                        onClick = {
                            if (isStealthMode) Toast.makeText(context, "وضع التخفي مفعّل 👻", Toast.LENGTH_SHORT).show()
                            else if (!isChatMuted) onSendEmoji(emoji)
                        },
                        shape = CircleShape,
                        color = if (isDark) DarkSurface else Color.White,
                        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE))
                    ) {
                        Text(emoji, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = if (isDark) DarkSurface else Color.White,
            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 7.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isRecordingAudioNote) {
                    Surface(onClick = { onStopAudioNote(false) }, shape = CircleShape, color = Color(0xFFFEE2E2), modifier = Modifier.size(34.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Delete, contentDescription = "إلغاء", tint = Color(0xFFDC2626), modifier = Modifier.size(18.dp)) }
                    }
                    Row(modifier = Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(9.dp).background(Color(0xFFEF4444), CircleShape))
                        Text("تسجيل بصمة... %02d:%02d".format(audioRecordSeconds / 60, audioRecordSeconds % 60), fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color(0xFFDC2626))
                    }
                    Surface(onClick = { onStopAudioNote(true) }, shape = CircleShape, color = Color(0xFF2563EB), shadowElevation = 2.dp, modifier = Modifier.size(34.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Send, contentDescription = "إرسال", tint = Color.White, modifier = Modifier.size(16.dp)) }
                    }
                } else {
                    if (isSendingImage) {
                        Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF2563EB)) }
                    } else {
                        Surface(
                            onClick = {
                                if (isStealthMode) Toast.makeText(context, "وضع التخفي مفعّل 👻", Toast.LENGTH_SHORT).show()
                                else if (!isChatMuted) onPickImage()
                                else Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                            },
                            shape = CircleShape,
                            color = if (isDark) DarkSurfaceVariant else Color(0xFFF1F5F9),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, contentDescription = "صورة", tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569), modifier = Modifier.size(18.dp)) }
                        }
                    }

                    if (isSendingAudioNote) {
                        Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF10B981)) }
                    } else {
                        Surface(
                            onClick = {
                                if (isStealthMode) Toast.makeText(context, "وضع التخفي مفعّل 👻", Toast.LENGTH_SHORT).show()
                                else if (!isChatMuted) onStartAudioNote()
                                else Toast.makeText(context, "تم تقييد الدردشة لك 🔇", Toast.LENGTH_SHORT).show()
                            },
                            shape = CircleShape,
                            color = if (isDark) DarkSurfaceVariant else Color(0xFFECFDF5),
                            border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFA7F3D0)),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.GraphicEq, contentDescription = "بصمة صوتية", tint = Color(0xFF10B981), modifier = Modifier.size(18.dp)) }
                        }
                    }

                    Surface(
                        onClick = onToggleIntercom,
                        shape = CircleShape,
                        color = if (isIntercomTalking) Color(0xFF10B981) else (if (isDark) DarkSurfaceVariant else Color(0xFFEFF6FF)),
                        border = BorderStroke(1.dp, if (isIntercomTalking) Color(0xFF059669) else (if (isDark) DarkBorder else Color(0xFFBFDBFE))),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) { Icon(if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone, contentDescription = "صوت", tint = if (isIntercomTalking) Color.White else Color(0xFF2563EB), modifier = Modifier.size(18.dp)) }
                    }

                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (chatInputText.isEmpty()) {
                            Text(
                                text = if (isStealthMode) "وضع التخفي: القراءة والمشاهدة فقط 👻" else if (isChatMuted) "تم تقييد الدردشة لك 🔇" else "اكتب رسالة...",
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
                            )
                        }
                        BasicTextField(
                            value = chatInputText,
                            onValueChange = onChatInputChange,
                            enabled = !isChatMuted && !isStealthMode,
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 12.sp, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A), fontFamily = TajawalFontFamily),
                            cursorBrush = SolidColor(if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                val t = chatInputText.trim()
                                if (t.isNotEmpty() && !isChatMuted && !isStealthMode) onSendText(t)
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    AnimatedVisibility(visible = chatInputText.trim().isNotEmpty() && !isStealthMode) {
                        Surface(
                            onClick = {
                                val t = chatInputText.trim()
                                if (t.isNotEmpty() && !isChatMuted && !isStealthMode) onSendText(t)
                            },
                            shape = CircleShape,
                            color = Color(0xFF2563EB),
                            shadowElevation = 2.dp,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Send, contentDescription = "إرسال", tint = Color.White, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SharedMediaCamerasPanel(
    allCameraEntries: List<YouTubeRoomUser>,
    currentUserId: String,
    isHost: Boolean,
    isStealthMode: Boolean,
    isDark: Boolean,
    isCameraActive: Boolean,
    isFrontCamera: Boolean,
    isIntercomTalking: Boolean,
    isMyVoiceModMuted: Boolean,
    cameraBoxShape: CameraBoxShape,
    cameraLayoutMode: YouTubeCameraLayoutMode,
    individuallyExpandedUserId: String?,
    locallyMutedAudioIds: MutableMap<String, Boolean>,
    isCameraSettingsOpen: Boolean,
    onToggleCameraSettings: () -> Unit,
    onToggleLocalCamera: () -> Unit,
    onFlipLocalCamera: () -> Unit,
    onToggleIntercom: () -> Unit,
    onSelectLayoutMode: (YouTubeCameraLayoutMode) -> Unit,
    onSelectBoxShape: (CameraBoxShape) -> Unit,
    onSelectIndividualExpand: (String?) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val activeBoxShape = when (cameraBoxShape) {
        CameraBoxShape.ROUNDED -> RoundedCornerShape(16.dp)
        CameraBoxShape.SQUARE -> RoundedCornerShape(4.dp)
        CameraBoxShape.CIRCLE -> CircleShape
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = { onToggleCameraSettings(); haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                shape = CircleShape,
                color = if (isCameraSettingsOpen) Color(0xFF2563EB) else (if (isDark) DarkSurface else Color.White),
                border = BorderStroke(1.dp, if (isCameraSettingsOpen) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFDBEAFE))),
                shadowElevation = 2.dp,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Settings, contentDescription = "إعدادات الكاميرا", tint = if (isCameraSettingsOpen) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF1E3A8A)), modifier = Modifier.size(16.dp)) }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                onClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onToggleLocalCamera() },
                shape = CircleShape,
                color = if (isCameraActive) Color(0xFFDC2626) else Color(0xFF10B981),
                shadowElevation = 2.dp,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(if (isCameraActive) Icons.Default.VideocamOff else Icons.Default.Videocam, contentDescription = "الكاميرا", tint = Color.White, modifier = Modifier.size(16.dp)) }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                onClick = {
                    if (isStealthMode) Toast.makeText(context, "وضع التخفي مفعّل 👻", Toast.LENGTH_SHORT).show()
                    else { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onFlipLocalCamera() }
                },
                shape = CircleShape,
                color = if (isDark) DarkSurface else Color.White,
                border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)),
                shadowElevation = 2.dp,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.FlipCameraAndroid, contentDescription = "تحويل الكاميرا", tint = if (isDark) DarkTextPrimary else Color(0xFF1E3A8A), modifier = Modifier.size(16.dp)) }
            }
        }

        AnimatedVisibility(visible = isCameraSettingsOpen) {
            Surface(shape = RoundedCornerShape(14.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFDBEAFE)), shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("تخطيط وحجم الكاميرات", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                        if (!isHost) Text("لصاحب الغرفة فقط 🔒", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = TajawalFontFamily, color = Color(0xFFD97706))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.alpha(if (isHost) 1f else 0.55f)) {
                        YouTubeCameraLayoutMode.values().toList().chunked(2).forEach { pair ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { mode ->
                                    val selected = cameraLayoutMode == mode
                                    Surface(
                                        onClick = {
                                            if (isHost) onSelectLayoutMode(mode)
                                            else Toast.makeText(context, "ترتيب مربعات الكاميرات متاح لصاحب الغرفة فقط 🔒", Toast.LENGTH_SHORT).show()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) Color(0xFF2563EB) else (if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)),
                                        border = BorderStroke(1.dp, if (selected) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0))),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(mode.label, fontSize = 9.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontFamily = TajawalFontFamily, color = if (selected) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp))
                                    }
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth().alpha(if (isHost) 1f else 0.55f), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("شكل الإطار:", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            CameraBoxShape.values().forEach { shape ->
                                val isSel = cameraBoxShape == shape
                                Surface(
                                    onClick = { if (isHost) onSelectBoxShape(shape) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (isSel) Color(0xFF2563EB) else (if (isDark) DarkSurfaceVariant else Color(0xFFF8FAFC)),
                                    border = BorderStroke(1.dp, if (isSel) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2E8F0)))
                                ) {
                                    Text(
                                        text = when (shape) {
                                            CameraBoxShape.ROUNDED -> "حواف ناعمة"
                                            CameraBoxShape.SQUARE -> "مربع"
                                            CameraBoxShape.CIRCLE -> "دائري"
                                        },
                                        fontSize = 9.5.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        fontFamily = TajawalFontFamily,
                                        color = if (isSel) Color.White else (if (isDark) DarkTextPrimary else Color(0xFF334155)),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val renderSlot: @Composable (YouTubeRoomUser, Modifier, Boolean) -> Unit = { entry, tileModifier, isLarge ->
                val isMeEntry = entry.id.equals(currentUserId, ignoreCase = true)
                val isRemoteMutedLocally = !isMeEntry && (locallyMutedAudioIds[entry.id.lowercase()] == true)
                val isEntryMuted = if (isMeEntry) !isIntercomTalking || isMyVoiceModMuted else (entry.isMutedVoice || isRemoteMutedLocally)
                val isIndivExpanded = individuallyExpandedUserId?.equals(entry.id, ignoreCase = true) == true
                YouTubeCameraTileWithVoiceBar(
                    entry = entry,
                    isMe = isMeEntry,
                    isLarge = isLarge,
                    boxShape = activeBoxShape,
                    isLocalCameraOn = isCameraActive,
                    isLocalFrontCamera = isFrontCamera,
                    isMuted = isEntryMuted,
                    isDark = isDark,
                    isIndividuallyExpanded = isIndivExpanded,
                    onToggleIndividualExpand = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelectIndividualExpand(if (isIndivExpanded) null else entry.id)
                    },
                    onToggleLocalCamera = onToggleLocalCamera,
                    onFlipLocalCamera = onFlipLocalCamera,
                    onToggleMute = {
                        if (isMeEntry) onToggleIntercom()
                        else {
                            val key = entry.id.lowercase()
                            val nextMuted = !(locallyMutedAudioIds[key] == true)
                            locallyMutedAudioIds[key] = nextMuted
                            ZegoCallManager.setRemoteUserAudioMuted(entry.id, nextMuted)
                        }
                    },
                    modifier = tileModifier
                )
            }

            val focused = individuallyExpandedUserId?.let { id -> allCameraEntries.find { it.id.equals(id, ignoreCase = true) } }
            if (focused != null) {
                renderSlot(focused, Modifier.fillMaxWidth().height(228.dp), true)
                val rest = allCameraEntries.filterNot { it.id.equals(focused.id, ignoreCase = true) }
                if (rest.isNotEmpty()) {
                    LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(rest, key = { it.id.lowercase() }) { sub -> renderSlot(sub, Modifier.size(width = 104.dp, height = 114.dp), false) }
                    }
                }
            } else when (cameraLayoutMode) {
                YouTubeCameraLayoutMode.ONE_LARGE_REST_SMALL -> {
                    if (allCameraEntries.isNotEmpty()) renderSlot(allCameraEntries[0], Modifier.fillMaxWidth().height(216.dp), true)
                    if (allCameraEntries.size > 1) {
                        LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(allCameraEntries.drop(1), key = { it.id.lowercase() }) { sub -> renderSlot(sub, Modifier.size(width = 104.dp, height = 114.dp), false) }
                        }
                    }
                }
                YouTubeCameraLayoutMode.TWO_LARGE_REST_SMALL -> {
                    val topPair = allCameraEntries.take(2)
                    val rest = allCameraEntries.drop(2)
                    if (topPair.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            topPair.forEach { renderSlot(it, Modifier.weight(1f).height(186.dp), true) }
                            if (topPair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                    if (rest.isNotEmpty()) {
                        LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(rest, key = { it.id.lowercase() }) { sub -> renderSlot(sub, Modifier.size(width = 104.dp, height = 114.dp), false) }
                        }
                    }
                }
                YouTubeCameraLayoutMode.ALL_LARGE -> allCameraEntries.forEach { renderSlot(it, Modifier.fillMaxWidth().height(216.dp), true) }
                YouTubeCameraLayoutMode.ALL_SMALL -> {
                    allCameraEntries.chunked(3).forEach { rowChunk ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowChunk.forEach { renderSlot(it, Modifier.weight(1f).height(128.dp), false) }
                            repeat(3 - rowChunk.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SharedMediaIntercomPanel(
    roomUsers: List<YouTubeRoomUser>,
    currentUserId: String,
    zegoAudioRoomId: String,
    roomTypeTag: String,
    isHost: Boolean,
    isAppOwner: Boolean,
    isDark: Boolean,
    isMutedByMod: Boolean,
    isIntercomTalking: Boolean,
    isPushToTalkMode: Boolean,
    isIntercomLoudspeaker: Boolean,
    isNoiseSuppressionEnabled: Boolean,
    isEchoCancellationEnabled: Boolean,
    isAutoGainControlEnabled: Boolean,
    micSensitivity: Float,
    shareVideoAudioEnabled: Boolean,
    onTogglePushToTalk: () -> Unit,
    onToggleLoudspeaker: (Boolean) -> Unit,
    onSetTalkingState: (Boolean) -> Unit,
    onToggleIntercom: () -> Unit,
    onMicSensitivityChange: (Float) -> Unit,
    onNoiseSuppressionChange: (Boolean) -> Unit,
    onEchoCancellationChange: (Boolean) -> Unit,
    onAutoGainChange: (Boolean) -> Unit,
    onShareVideoAudioChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val activeSpeakers = roomUsers.filter { it.isSpeaking || (it.id == currentUserId && isIntercomTalking) }
    val pulseTransition = rememberInfiniteTransition(label = "shared_mic_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(animation = tween(850, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "shared_mic_scale"
    )

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onTogglePushToTalk,
                shape = RoundedCornerShape(14.dp),
                color = if (isPushToTalkMode) (if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)) else (if (isDark) DarkSurface else Color.White),
                border = BorderStroke(1.dp, if (isPushToTalkMode) Color(0xFF2563EB) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))),
                shadowElevation = 1.dp,
                modifier = Modifier.weight(1f).height(46.dp)
            ) {
                Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Box(modifier = Modifier.size(26.dp).background(Color(0xFF2563EB).copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (isPushToTalkMode) Icons.Default.TouchApp else Icons.Default.Mic, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(15.dp))
                    }
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(if (isPushToTalkMode) "اضغط باستمرار" else "مايك مفتوح", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                }
            }

            Surface(
                onClick = { onToggleLoudspeaker(!isIntercomLoudspeaker) },
                shape = RoundedCornerShape(14.dp),
                color = if (isIntercomLoudspeaker) (if (isDark) Color(0xFF064E3B).copy(alpha = 0.5f) else Color(0xFFECFDF5)) else (if (isDark) DarkSurface else Color.White),
                border = BorderStroke(1.dp, if (isIntercomLoudspeaker) Color(0xFF10B981) else (if (isDark) DarkBorder else Color(0xFFE2EAFD))),
                shadowElevation = 1.dp,
                modifier = Modifier.weight(1f).height(46.dp)
            ) {
                Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Box(modifier = Modifier.size(26.dp).background((if (isIntercomLoudspeaker) Color(0xFF10B981) else Color(0xFF64748B)).copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (isIntercomLoudspeaker) Icons.Default.VolumeUp else Icons.Default.Hearing, contentDescription = null, tint = if (isIntercomLoudspeaker) Color(0xFF10B981) else (if (isDark) DarkTextSecondary else Color(0xFF64748B)), modifier = Modifier.size(15.dp))
                    }
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(if (isIntercomLoudspeaker) "مكبر الصوت" else "سماعة الأذن", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isIntercomLoudspeaker) (if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)) else (if (isDark) DarkTextPrimary else Color(0xFF0F172A)))
                }
            }
        }

        Box(modifier = Modifier.size(164.dp), contentAlignment = Alignment.Center) {
            if (isIntercomTalking && !isMutedByMod) {
                Box(modifier = Modifier.size(134.dp).scale(pulseScale).background(Color(0xFF10B981).copy(alpha = 0.18f), CircleShape))
                Box(modifier = Modifier.size(150.dp).scale(pulseScale * 0.96f).border(2.dp, Color(0xFF10B981).copy(alpha = 0.35f), CircleShape))
            } else if (!isMutedByMod) {
                Box(modifier = Modifier.size(136.dp).border(1.5.dp, Color(0xFF2563EB).copy(alpha = 0.18f), CircleShape))
            }

            val micModifier = if (isPushToTalkMode) {
                Modifier.pointerInput(isPushToTalkMode, isMutedByMod) {
                    detectTapGestures(onPress = {
                        if (isMutedByMod) {
                            Toast.makeText(context, "المايكروفون مكتوم من قبل المشرف 🔇", Toast.LENGTH_SHORT).show()
                            return@detectTapGestures
                        }
                        onSetTalkingState(true)
                        try { tryAwaitRelease() } finally { onSetTalkingState(false) }
                    })
                }
            } else {
                Modifier.clickable { onToggleIntercom() }
            }

            val micGradient = when {
                isMutedByMod -> listOf(Color(0xFF64748B), Color(0xFF475569))
                isIntercomTalking -> listOf(Color(0xFF10B981), Color(0xFF059669))
                else -> listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
            }

            Box(
                modifier = Modifier
                    .size(120.dp)
                    .shadow(12.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(micGradient), CircleShape)
                    .border(4.dp, if (isDark) DarkSurface else Color.White, CircleShape)
                    .then(micModifier),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(if (isMutedByMod) Icons.Default.MicOff else if (isIntercomTalking) Icons.Default.Mic else Icons.Default.MicNone, contentDescription = "تحدث", tint = Color.White, modifier = Modifier.size(44.dp))
                    Text(
                        text = when {
                            isMutedByMod -> "مكتوم"
                            isIntercomTalking -> "يبث الآن"
                            isPushToTalkMode -> "اضغط"
                            else -> "تحدث"
                        },
                        fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White.copy(alpha = 0.92f)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = when {
                isMutedByMod -> if (isDark) Color(0xFF450A0A) else Color(0xFFFEF2F2)
                isIntercomTalking -> if (isDark) Color(0xFF064E3B).copy(alpha = 0.6f) else Color(0xFFECFDF5)
                else -> if (isDark) DarkSurface else Color.White
            },
            border = BorderStroke(1.dp, when {
                isMutedByMod -> Color(0xFFEF4444).copy(alpha = 0.4f)
                isIntercomTalking -> Color(0xFF10B981).copy(alpha = 0.5f)
                else -> if (isDark) DarkBorder else Color(0xFFE2EAFD)
            })
        ) {
            Text(
                text = when {
                    isMutedByMod -> "المايك مكتوم من قبل المشرف 🔇"
                    isIntercomTalking -> "البث الصوتي المباشر نشط الآن 🎙️"
                    isPushToTalkMode -> "اضغط مطولاً على الميكروفون للتحدث"
                    else -> "اضغط لفتح الميكروفون والتحدث مع الجميع"
                },
                fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily,
                color = when {
                    isMutedByMod -> Color(0xFFEF4444)
                    isIntercomTalking -> if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
                    else -> if (isDark) DarkTextPrimary else Color(0xFF1E3A8A)
                },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }

        if (activeSpeakers.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                items(activeSpeakers.distinctBy { it.id.lowercase() }, key = { it.id.lowercase() }) { speaker ->
                    Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) Color(0xFF052E16) else Color(0xFFECFDF5), border = BorderStroke(1.dp, Color(0xFF10B981))) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(14.dp))
                            Text(if (speaker.id == currentUserId) "أنت تتحدث" else speaker.name, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857))
                        }
                    }
                }
            }
        } else {
            Text("الصوت مباشر بجودة عالية لجميع المتواجدين داخل الغرفة", fontSize = 10.5.sp, color = if (isDark) DarkTextSecondary else Color(0xFF64748B), fontFamily = TajawalFontFamily)
        }

        MicrophoneSensitivitySliderCard(micSensitivity = micSensitivity, onSensitivityChange = onMicSensitivityChange, isDark = isDark)
        ZegoLiveDiagnosticsCard(context = context, roomId = zegoAudioRoomId, roomType = roomTypeTag, isDark = isDark)

        Surface(shape = RoundedCornerShape(16.dp), color = if (isDark) DarkSurface else Color.White, border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFE2EAFD)), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(20.dp))
                    Text("إعدادات الصوت الاحترافية 🎙️", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                }
                SettingsSwitchRow("إلغاء الضوضاء الذكي (AI Noise Suppression)", "تصفية صوت الرياح والتشويش المحيط بالميكروفون", isNoiseSuppressionEnabled, isDark, onNoiseSuppressionChange)
                SettingsSwitchRow("مانع الصدى الصوتي (Echo Cancellation - AEC)", "منع ارتداد صوت البث داخل الميكروفون", isEchoCancellationEnabled, isDark, onEchoCancellationChange)
                SettingsSwitchRow("التحكم التلقائي بمستوى الصوت (Auto Gain Control)", "موازنة علو وانخفاض صوت المتحدثين تلقائياً", isAutoGainControlEnabled, isDark, onAutoGainChange)
                SettingsSwitchRow("إخراج الصوت عبر مكبر الصوت الخارجي", "صوت الهوكي توكي يخرج من مكبر الصوت الرئيسي", isIntercomLoudspeaker, isDark) {
                    onToggleLoudspeaker(it)
                    ZegoCallManager.setSpeakerEnabled(context, it)
                    RealVoipEngine.setSpeaker(context, it)
                }
                SettingsSwitchRow("وضع الضغط للتحدث (Push-To-Talk)", "التحدث فقط عند الاستمرار بالضغط، أو المايك المفتوح بنقرة واحدة", isPushToTalkMode, isDark) {
                    onTogglePushToTalk()
                }
                SettingsSwitchRow(
                    title = "بث صوت العرض للأعضاء 🔊",
                    subtitle = if (!isHost && !isAppOwner) "متاح لمضيف الغرفة فقط لتجنب تداخل الأصوات" else "بث صوت البث من ExoPlayer عبر غرفة الصوت مع كتم الصوت المحلي لدى المستمعين",
                    checked = shareVideoAudioEnabled,
                    isDark = isDark,
                    onCheckedChange = onShareVideoAudioChange
                )
            }
        }
    }
}

@Composable
internal fun SharedMediaUsersPanel(
    roomUsers: List<YouTubeRoomUser>,
    currentUserId: String,
    isHost: Boolean,
    isAppOwner: Boolean,
    isStealthMode: Boolean,
    isDark: Boolean,
    selectedUserId: String?,
    onSelectUserId: (String?) -> Unit,
    onAction: (YouTubeRoomUser, String) -> Unit,
    onGreetUser: (YouTubeRoomUser) -> Unit,
    onLeaveClick: () -> Unit,
    onInviteFriendsClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "shared_invite_friends_header_card") {
            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onInviteFriendsClick()
                },
                shape = RoundedCornerShape(16.dp),
                color = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.28f) else Color(0xFFEFF6FF),
                border = BorderStroke(1.dp, if (isDark) Color(0xFF2563EB).copy(alpha = 0.45f) else Color(0xFFBFDBFE)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PersonAdd,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "دعوة الأصدقاء",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
                        )
                        Text(
                            text = "أضف أصدقاءك للانضمام فوراً والمشاهدة معك",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (isDark) DarkTextSecondary else Color(0xFF475569),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        shadowElevation = 2.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Brush.horizontalGradient(listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))), RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.GroupAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("دعوة", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        items(roomUsers.distinctBy { it.id.lowercase() }, key = { it.id.lowercase() }) { user ->
            val isSelected = selectedUserId == user.id
            val isMe = user.id.equals(currentUserId, ignoreCase = true)
            val canManage = (isHost || isAppOwner) && !isMe

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectUserId(if (isSelected) null else user.id) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(modifier = Modifier.size(38.dp).background(user.avatarBg, CircleShape), contentAlignment = Alignment.Center) {
                            Text(user.name.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            if (user.isSpeaking) {
                                Box(modifier = Modifier.size(10.dp).align(Alignment.BottomEnd).background(Color(0xFF10B981), CircleShape).border(1.5.dp, if (isDark) DarkSurface else Color.White, CircleShape))
                            }
                        }
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(user.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDark) DarkTextPrimary else Color(0xFF0F172A))
                                if (user.isSpeaking) Text("🎙️ يتحدث", fontSize = 9.sp, color = Color(0xFF10B981), fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily)
                            }
                            Text(user.role, fontSize = 10.sp, color = if (isDark) DarkTextSecondary else Color(0xFF64748B), fontFamily = TajawalFontFamily)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (user.isMutedVoice) Icon(Icons.Default.MicOff, contentDescription = null, tint = Color(0xFFDC2626), modifier = Modifier.size(15.dp))
                        if (user.canChangeVideo) Icon(Icons.Default.SmartDisplay, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(15.dp))
                        if (canManage || isMe) Icon(if (isSelected) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = "خيارات", tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B), modifier = Modifier.size(18.dp))
                    }
                }

                AnimatedVisibility(visible = isSelected) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (canManage) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InlinePermissionChip(
                                    label = if (user.role.contains("مشرف")) "إلغاء الإشراف" else "ترقية لمشرف 🛡️",
                                    icon = Icons.Default.Shield,
                                    color = Color(0xFF2563EB),
                                    modifier = Modifier.weight(1f)
                                ) { onAction(user, if (user.role.contains("مشرف")) "DEMOTE" else "SET_MODERATOR") }
                                InlinePermissionChip(
                                    label = if (user.canChangeVideo) "منع التحكم 🔒" else "سماح بالتحكم 🎬",
                                    icon = Icons.Default.SmartDisplay,
                                    color = if (user.canChangeVideo) Color(0xFFDC2626) else Color(0xFF10B981),
                                    modifier = Modifier.weight(1f)
                                ) { onAction(user, if (user.canChangeVideo) "RESTRICT_VIDEO" else "ALLOW_VIDEO") }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InlinePermissionChip(
                                    label = if (user.isMutedVoice) "تشغيل المايك 🎙️" else "كتم المايك 🔇",
                                    icon = if (user.isMutedVoice) Icons.Default.Mic else Icons.Default.MicOff,
                                    color = Color(0xFFD97706),
                                    modifier = Modifier.weight(1f)
                                ) { onAction(user, if (user.isMutedVoice) "UNMUTE_VOICE" else "MUTE_VOICE") }
                                InlinePermissionChip(
                                    label = if (user.isMutedChat) "سماح بالدردشة 💬" else "حظر الدردشة 🚫",
                                    icon = Icons.Default.ChatBubbleOutline,
                                    color = Color(0xFF9333EA),
                                    modifier = Modifier.weight(1f)
                                ) { onAction(user, if (user.isMutedChat) "UNMUTE_CHAT" else "MUTE_CHAT") }
                            }
                            InlinePermissionChip(label = "طرد العضو من الغرفة 🚪", icon = Icons.Default.ExitToApp, color = Color(0xFFEF4444), modifier = Modifier.fillMaxWidth()) {
                                onAction(user, "KICK")
                            }
                        } else if (isMe) {
                            InlinePermissionChip(label = "مغادرة الغرفة 🚪", icon = Icons.Default.Logout, color = Color(0xFFEF4444), modifier = Modifier.fillMaxWidth()) { onLeaveClick() }
                        } else {
                            InlinePermissionChip(label = "إرسال تحية 👋", icon = Icons.Default.WavingHand, color = Color(0xFF2563EB), modifier = Modifier.fillMaxWidth()) {
                                if (!isStealthMode) onGreetUser(user)
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = if (isDark) DarkBorder else Color(0xFFF1F5F9), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
internal fun SharedMediaExitConfirmDialog(
    onDismiss: () -> Unit,
    onConfirmExit: () -> Unit,
    isHostOrOwner: Boolean = false,
    onConfirmEndAndDeleteRoom: (() -> Unit)? = null
) {
    val isDialogDark = isAppInDarkTheme()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = AppSettingsManager.composeRoomSecurePolicy())
    ) {
        AppSettingsManager.EnforceSecureRoomDialogWindow()
        Surface(
            modifier = Modifier.fillMaxWidth(0.85f).clip(RoundedCornerShape(22.dp)),
            shape = RoundedCornerShape(22.dp),
            color = if (isDialogDark) DarkSurface else Color.White,
            border = BorderStroke(1.dp, if (isDialogDark) DarkBorder else Color(0xFFE2E8F0)),
            shadowElevation = 10.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(50.dp).background(if (isDialogDark) Color(0xFF450A0A) else Color(0xFFFEF2F2), CircleShape).border(1.dp, Color(0xFFFECACA).copy(alpha = if (isDialogDark) 0.35f else 1f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(24.dp))
                }
                Text("هل تود الخروج من الغرفة؟", fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = if (isDialogDark) DarkTextPrimary else Color(0xFF0F172A), textAlign = TextAlign.Center)
                Text(
                    if (isHostOrOwner && onConfirmEndAndDeleteRoom != null)
                        "يمكنك الخروج مؤقتاً أو إنهاء وحذف الغرفة للجميع لتنتهي صلاحية الدخول فوراً."
                    else
                        "يمكنك العودة للانضمام إلى الغرفة لاحقاً.",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = if (isDialogDark) DarkTextSecondary else Color(0xFF64748B),
                    textAlign = TextAlign.Center
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (isDialogDark) DarkSurfaceVariant else Color(0xFFF1F5F9), contentColor = if (isDialogDark) DarkTextPrimary else Color(0xFF334155)),
                        border = BorderStroke(1.dp, if (isDialogDark) DarkBorder else Color(0xFFCBD5E1))
                    ) { Text("لا", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily) }
                    Button(
                        onClick = onConfirmExit,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB), contentColor = Color.White)
                    ) { Text(if (isHostOrOwner && onConfirmEndAndDeleteRoom != null) "خروج مؤقت" else "نعم", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily) }
                }
                if (isHostOrOwner && onConfirmEndAndDeleteRoom != null) {
                    Button(
                        onClick = onConfirmEndAndDeleteRoom,
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                    ) { Text("إنهاء وإغلاق الغرفة للجميع 🗑️", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily) }
                }
            }
        }
    }
}

@Composable
internal fun SharedMediaInviteFriendsDialog(
    roomId: String,
    roomTitle: String,
    roomCode: String,
    privacyMode: RoomPrivacyMode,
    currentUserId: String,
    friendsForInvite: List<FriendItem>,
    isLoadingInviteFriends: Boolean,
    invitedFriendIds: MutableList<String>,
    onDismiss: () -> Unit,
    onInviteSucceeded: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val isDialogDark = tokens.isDark
    val modalBg = tokens.dialogContainer
    val modalBorder = tokens.border
    val modalTextPrimary = tokens.textPrimary
    val modalTextSecondary = tokens.textSecondary
    val searchContainerBg = tokens.pillBg
    var inviteSearchQuery by remember { mutableStateOf("") }
    var sendingInviteFriendId by remember { mutableStateOf<String?>(null) }

    val filteredFriends = remember(inviteSearchQuery, friendsForInvite, currentUserId) {
        val q = inviteSearchQuery.trim()
        friendsForInvite.filter { f ->
            !f.id.equals(currentUserId, true) && (q.isEmpty() || f.name.contains(q, true) || f.username.contains(q, true))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = AppSettingsManager.composeRoomSecurePolicy())
    ) {
        AppSettingsManager.EnforceSecureRoomDialogWindow()
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(shape = RoundedCornerShape(24.dp), color = modalBg, border = BorderStroke(1.dp, modalBorder), shadowElevation = 12.dp, modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.76f)) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tokens.primarySoft), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, tint = tokens.primary, modifier = Modifier.size(18.dp))
                            }
                            Column {
                                Text("إضافة صديق إلى الغرفة", fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = modalTextPrimary)
                                Text(roomTitle, fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = modalTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp).background(searchContainerBg, CircleShape)) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = modalTextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }

                    OutlinedTextField(
                        value = inviteSearchQuery,
                        onValueChange = { inviteSearchQuery = it },
                        placeholder = { Text("ابحث عن صديق...", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = modalTextSecondary) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = tokens.primary, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = modalTextPrimary,
                            unfocusedTextColor = modalTextPrimary,
                            focusedBorderColor = tokens.primary,
                            unfocusedBorderColor = modalBorder,
                            focusedContainerColor = searchContainerBg,
                            unfocusedContainerColor = searchContainerBg,
                            cursorColor = tokens.primary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (isLoadingInviteFriends && friendsForInvite.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFF2563EB), modifier = Modifier.size(30.dp)) }
                    } else if (filteredFriends.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("لا توجد نتائج مطابقة", fontSize = 13.sp, fontFamily = TajawalFontFamily, color = modalTextSecondary) }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filteredFriends, key = { it.id }) { friend ->
                                val isAlreadyInvited = invitedFriendIds.contains(friend.id)
                                val isSendingThis = sendingInviteFriendId == friend.id
                                Surface(shape = RoundedCornerShape(14.dp), color = if (isDialogDark) DarkSurfaceVariant else Color(0xFFF8FAFC), border = BorderStroke(1.dp, modalBorder), modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFDBEAFE)), contentAlignment = Alignment.Center) {
                                            Text(friend.name.take(1).uppercase(), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(friend.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = modalTextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (friend.username.isNotBlank()) Text("@${friend.username}", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = modalTextSecondary, maxLines = 1)
                                        }
                                        Button(
                                            onClick = {
                                                if (isSendingThis || isAlreadyInvited) return@Button
                                                sendingInviteFriendId = friend.id
                                                YouTubeRoomManager.inviteFriendToRoom(context, roomId, roomTitle, roomCode, privacyMode, friend.id) { ok, msg ->
                                                    sendingInviteFriendId = null
                                                    if (ok) {
                                                        if (!invitedFriendIds.contains(friend.id)) invitedFriendIds.add(friend.id)
                                                        onInviteSucceeded?.invoke(friend.id)
                                                        Toast.makeText(context, "تم إرسال الدعوة إلى ${friend.name}", Toast.LENGTH_SHORT).show()
                                                    } else Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            enabled = !isSendingThis,
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = if (isAlreadyInvited) Color(0xFF10B981) else Color(0xFF2563EB)),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Text(if (isAlreadyInvited) "تمت الدعوة" else "دعوة", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = Color.White)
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

@Composable
internal fun SharedMediaExitRoomSettingsCard(
    isHost: Boolean,
    isStealthMode: Boolean,
    canDeleteRoom: Boolean,
    isDark: Boolean,
    onLeaveClick: () -> Unit,
    onDeleteRoomClick: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isDark) DarkSurface else Color.White,
        border = BorderStroke(1.dp, if (isDark) DarkBorder else Color(0xFFFECACA)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = Icons.Default.Logout,
                    contentDescription = null,
                    tint = Color(0xFFEF4444),
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (isHost) "إنهاء الغرفة للمشرف" else "مغادرة الغرفة",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFFDC2626)
                )
            }
            Text(
                text = if (isHost)
                    "بصفتك المضيف، سيؤدي خروجك إلى إغلاق الغرفة وإنهاء المشاهدة المتزامنة لجميع المشاركين."
                else
                    "يمكنك مغادرة الغرفة والعودة في أي وقت عبر رابط أو كود الغرفة.",
                fontSize = 10.sp,
                fontFamily = TajawalFontFamily,
                color = if (isDark) DarkTextSecondary else Color(0xFF64748B)
            )

            Surface(
                onClick = onLeaveClick,
                shape = RoundedCornerShape(13.dp),
                color = Color.Transparent,
                shadowElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(listOf(Color(0xFFEF4444), Color(0xFFB91C1C))),
                            RoundedCornerShape(13.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ExitToApp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isHost && !isStealthMode) "إنهاء الغرفة وإغلاقها للجميع 🚪" else "مغادرة الغرفة الآن 🚪",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color.White
                        )
                    }
                }
            }

            if (canDeleteRoom && onDeleteRoomClick != null) {
                Surface(
                    onClick = onDeleteRoomClick,
                    shape = RoundedCornerShape(13.dp),
                    color = Color(0xFF991B1B),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteForever,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "حذف وإنهاء الغرفة نهائياً 🗑️",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

private fun viewHeightOrZero(v: Float): Float = if (v > 0f) v else 1f

// ============================================================================
// UNIFIED EDGE-TO-EDGE FULLSCREEN LANDSCAPE SYSTEM (ALL ROOMS)
// ============================================================================

internal fun findHostActivityForFullscreen(context: Context): Activity? {
    var cur: Context? = context
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}

internal object FullscreenOverlayHost {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    var onBackPressed by mutableStateOf<(() -> Unit)?>(null)
    var ownerToken: Any? = null
}

internal fun configureImmersiveFullscreenWindow(
    window: Window?,
    enable: Boolean,
    isDialogWindow: Boolean = false
) {
    if (window == null) return
    runCatching {
        if (isDialogWindow && enable) {
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            window.setDimAmount(0f)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = if (enable) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            }
            window.attributes = attrs
        }
        if (enable) {
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            if (isDialogWindow) {
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }
        } else {
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            if (isDialogWindow) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enable) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
internal fun ImmersiveLandscapeFullscreenEffect(active: Boolean, portraitMode: Boolean = false) {
    val context = LocalContext.current
    LaunchedEffect(active, portraitMode) {
        val activity = findHostActivityForFullscreen(context) ?: return@LaunchedEffect
        if (active) {
            runCatching {
                activity.requestedOrientation = if (portraitMode) {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                configureImmersiveFullscreenWindow(activity.window, enable = true, isDialogWindow = false)
            }
        }
    }
    DisposableEffect(active) {
        val activity = findHostActivityForFullscreen(context)
        if (active && activity != null) {
            runCatching {
                configureImmersiveFullscreenWindow(activity.window, enable = true, isDialogWindow = false)
            }
            onDispose {
                runCatching {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    configureImmersiveFullscreenWindow(activity.window, enable = false, isDialogWindow = false)
                }
            }
        } else {
            onDispose { }
        }
    }
}

internal object DisplayEnhancementPrefs {
    private const val PREF_NAME = "almahala_display_enhance_prefs"
    private const val KEY_BRIGHTNESS = "screen_brightness" // -1f = auto system brightness, else 0.15f..1.0f
    private const val KEY_CLARITY = "display_clarity" // 0.0f..1.0f

    var brightnessState by mutableFloatStateOf(-1f)
        private set
    var clarityState by mutableFloatStateOf(0f)
        private set
    @Volatile private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        val b = p.getFloat(KEY_BRIGHTNESS, -1f)
        brightnessState = if (b < 0f) -1f else b.coerceIn(0.15f, 1.0f)
        clarityState = p.getFloat(KEY_CLARITY, 0f).coerceIn(0f, 1.0f)
    }

    fun setBrightness(context: Context, value: Float) {
        loaded = true
        val clean = if (value < 0f) -1f else value.coerceIn(0.15f, 1.0f)
        brightnessState = clean
        prefs(context).edit().putFloat(KEY_BRIGHTNESS, clean).apply()
    }

    fun setClarity(context: Context, value: Float) {
        loaded = true
        val clean = value.coerceIn(0f, 1.0f)
        clarityState = clean
        prefs(context).edit().putFloat(KEY_CLARITY, clean).apply()
    }
}

@Composable
internal fun DisplayEnhancementEffect() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        DisplayEnhancementPrefs.ensureLoaded(context)
    }
    val brightness = DisplayEnhancementPrefs.brightnessState
    DisposableEffect(context, brightness) {
        val window = findHostActivityForFullscreen(context)?.window
        val lp = window?.attributes
        if (lp != null) {
            lp.screenBrightness = if (brightness < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                brightness.coerceIn(0.15f, 1.0f)
            }
            try { window.attributes = lp } catch (_: Throwable) {}
        }
        onDispose { }
    }
}

internal fun Modifier.displayClarityFilter(clarity: Float): Modifier {
    val c = clarity.coerceIn(0f, 1f)
    if (c <= 0.01f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    return this.graphicsLayer {
        // GPU-accelerated clarity enhancement: crisp contrast boost + natural saturation + subtle lift
        val contrast = 1f + (c * 0.34f)
        val translate = (-(contrast - 1f) * 128f) + (c * 7f)
        val saturation = 1f + (c * 0.24f)
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val satMatrix = ColorMatrix().apply { setSaturation(saturation) }
        contrastMatrix.postConcat(satMatrix)
        renderEffect = RenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(contrastMatrix)
        ).asComposeRenderEffect()
    }
}

@Composable
internal fun SharedDisplayEnhancementSliders(
    isDark: Boolean = true,
    onInteract: () -> Unit = {}
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { DisplayEnhancementPrefs.ensureLoaded(context) }
    val brightness = DisplayEnhancementPrefs.brightnessState
    val clarity = DisplayEnhancementPrefs.clarityState
    val textPrimary = if (isDark) Color.White.copy(alpha = 0.90f) else Color(0xFF0F172A)
    val trackInactive = if (isDark) Color.White.copy(alpha = 0.20f) else Color(0xFFCBD5E1)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Brightness6,
                    contentDescription = null,
                    tint = Color(0xFFFBBF24),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "السطوع",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textPrimary,
                    fontFamily = TajawalFontFamily
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = if (brightness < 0f) "تلقائي" else "${(brightness * 100).toInt()}%",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFBBF24),
                    fontFamily = TajawalFontFamily
                )
                if (brightness >= 0f) {
                    Surface(
                        onClick = {
                            onInteract()
                            DisplayEnhancementPrefs.setBrightness(context, -1f)
                        },
                        shape = RoundedCornerShape(6.dp),
                        color = if (isDark) Color.White.copy(alpha = 0.12f) else Color(0xFFE2E8F0)
                    ) {
                        Text(
                            text = "تلقائي",
                            fontSize = 7.8.sp,
                            fontWeight = FontWeight.Bold,
                            color = textPrimary,
                            fontFamily = TajawalFontFamily,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                        )
                    }
                }
            }
        }
        Slider(
            value = if (brightness < 0f) 0.65f else brightness,
            onValueChange = { v ->
                onInteract()
                DisplayEnhancementPrefs.setBrightness(context, v.coerceIn(0.15f, 1.0f))
            },
            valueRange = 0.15f..1.0f,
            modifier = Modifier.fillMaxWidth().height(20.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFFFBBF24),
                activeTrackColor = Color(0xFFF59E0B),
                inactiveTrackColor = trackInactive
            )
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.HighQuality,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "قوة الوضوح",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textPrimary,
                    fontFamily = TajawalFontFamily
                )
            }
            Text(
                text = if (clarity <= 0.01f) "طبيعي" else "+${(clarity * 100).toInt()}%",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF38BDF8),
                fontFamily = TajawalFontFamily
            )
        }
        Slider(
            value = clarity,
            onValueChange = { v ->
                onInteract()
                DisplayEnhancementPrefs.setClarity(context, v.coerceIn(0f, 1.0f))
            },
            valueRange = 0f..1.0f,
            modifier = Modifier.fillMaxWidth().height(20.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF38BDF8),
                activeTrackColor = Color(0xFF0284C7),
                inactiveTrackColor = trackInactive
            )
        )
    }
}

@Composable
internal fun SharedDisplayEnhancementIconButton(
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { DisplayEnhancementPrefs.ensureLoaded(context) }
    var expanded by remember { mutableStateOf(false) }
    val isEnhanced = DisplayEnhancementPrefs.brightnessState >= 0f || DisplayEnhancementPrefs.clarityState > 0.01f
    val cardColor = if (isDark) DarkSurface else Color.White
    val borderColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = !expanded },
            shape = RoundedCornerShape(12.dp),
            color = if (isEnhanced) Color(0xFF0284C7).copy(alpha = if (isDark) 0.25f else 0.12f) else cardColor,
            border = BorderStroke(1.dp, if (isEnhanced) Color(0xFF38BDF8).copy(alpha = 0.6f) else borderColor),
            modifier = Modifier.width(38.dp).height(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Brightness6,
                    contentDescription = "السطوع والوضوح",
                    tint = if (isEnhanced) Color(0xFFF59E0B) else Color(0xFF2563EB),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(236.dp)
                .background(if (isDark) Color(0xFF0B1220) else Color.White)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "السطوع وقوة الوضوح",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color.White else Color(0xFF0F172A),
                        fontFamily = TajawalFontFamily
                    )
                    SharedDisplayEnhancementSliders(isDark = isDark)
                }
            }
        }
    }
}

internal object FullscreenHudPrefs {
    private const val PREF_NAME = "almahala_fullscreen_hud_prefs"
    private const val KEY_VOICE = "show_voice"
    private const val KEY_CAMERA = "show_camera"
    private const val KEY_CHAT = "show_chat"
    private const val KEY_MEMBERS = "show_members_chip"
    private const val KEY_SEEK_BAR = "show_seek_bar"
    private const val KEY_FILL = "fill_screen"
    private const val KEY_CAMERA_ALPHA = "camera_alpha"
    private const val KEY_CAMERA_SIZE = "camera_size_mode"
    private const val KEY_CAMERA_LAYOUT = "camera_layout_mode"
    private const val KEY_PORTRAIT_LAYOUT = "portrait_live_layout_mode_v2"
    private const val KEY_VOICE_ALPHA = "voice_alpha"

    const val CAMERA_SIZE_SMALL = 0
    const val CAMERA_SIZE_MEDIUM = 1
    const val CAMERA_SIZE_LARGE = 2

    // Pro Broadcast Landscape Camera Layout Presets
    const val CAM_LAYOUT_GRID = 0              // شبكة متوازنة
    const val CAM_LAYOUT_HOST_BIG = 1          // المضيف كبير + البقية صغار
    const val CAM_LAYOUT_DUAL_BIG = 2          // كاميرتان كبيرتان + البقية صغار
    const val CAM_LAYOUT_SPEAKER_BIG = 3       // المتحدث الحالي كبير تلقائياً + البقية صغار
    const val CAM_LAYOUT_VERTICAL_STRIP = 4    // شريط عمودي جانبي
    const val CAM_LAYOUT_HORIZONTAL_STRIP = 5  // شريط أفقي
    const val CAM_LAYOUT_PIP_STACK = 6         // صورة داخل صورة (PiP)

    // Pro Portrait Live-Broadcast Layouts (6 switchable TikTok/Bigo-style modes)
    const val PORTRAIT_LAYOUT_SPLIT = 0        // مقسوم: الفيديو فوق والكاميرات أسفل
    const val PORTRAIT_LAYOUT_HERO_HOST_PIP = 1 // كاميرا المضيف/المختار طولي كامل + الفيديو بالجانب
    const val PORTRAIT_LAYOUT_DUAL_VERTICAL = 2 // ثنائي عمودي: الفيديو + الكاميرا المختارة + ضيوف أسفل
    const val PORTRAIT_LAYOUT_LIVE_CHAT = 3    // بث وتعليقات (الوضع الافتراضي العمودي)
    const val PORTRAIT_LAYOUT_GROUP_GRID = 4   // شبكة ضيوف جماعية 2×N + فيديو مدمج أعلى
    const val PORTRAIT_LAYOUT_CINEMA_STAGE = 5 // مسرح الكاميرا الكامل + شريط سفلي للتبديل السريع

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun keyFor(base: String, isPortrait: Boolean): String = if (isPortrait) "${base}_p" else base

    fun showVoice(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_VOICE, isPortrait), true)
    fun setShowVoice(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_VOICE, isPortrait), v).apply()
    }

    fun showCamera(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_CAMERA, isPortrait), true)
    fun setShowCamera(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_CAMERA, isPortrait), v).apply()
    }

    fun showChat(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_CHAT, isPortrait), true)
    fun setShowChat(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_CHAT, isPortrait), v).apply()
    }

    fun showMembersChip(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_MEMBERS, isPortrait), true)
    fun setShowMembersChip(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_MEMBERS, isPortrait), v).apply()
    }

    fun showSeekBar(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_SEEK_BAR, isPortrait), true)
    fun setShowSeekBar(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_SEEK_BAR, isPortrait), v).apply()
    }

    fun fillScreen(context: Context, isPortrait: Boolean = false): Boolean =
        prefs(context).getBoolean(keyFor(KEY_FILL, isPortrait), true)
    fun setFillScreen(context: Context, v: Boolean, isPortrait: Boolean = false) {
        prefs(context).edit().putBoolean(keyFor(KEY_FILL, isPortrait), v).apply()
    }

    fun cameraAlpha(context: Context, isPortrait: Boolean = false): Float =
        prefs(context).getFloat(keyFor(KEY_CAMERA_ALPHA, isPortrait), 0.94f).coerceIn(0.25f, 1.0f)
    fun setCameraAlpha(context: Context, v: Float, isPortrait: Boolean = false) {
        prefs(context).edit().putFloat(keyFor(KEY_CAMERA_ALPHA, isPortrait), v.coerceIn(0.25f, 1.0f)).apply()
    }

    fun cameraSizeMode(context: Context, isPortrait: Boolean = false): Int =
        prefs(context).getInt(keyFor(KEY_CAMERA_SIZE, isPortrait), CAMERA_SIZE_MEDIUM).coerceIn(0, 2)
    fun setCameraSizeMode(context: Context, mode: Int, isPortrait: Boolean = false) {
        prefs(context).edit().putInt(keyFor(KEY_CAMERA_SIZE, isPortrait), mode.coerceIn(0, 2)).apply()
    }

    fun cameraLayoutMode(context: Context, isPortrait: Boolean = false): Int =
        prefs(context).getInt(keyFor(KEY_CAMERA_LAYOUT, isPortrait), CAM_LAYOUT_GRID).coerceIn(0, 6)
    fun setCameraLayoutMode(context: Context, mode: Int, isPortrait: Boolean = false) {
        prefs(context).edit().putInt(keyFor(KEY_CAMERA_LAYOUT, isPortrait), mode.coerceIn(0, 6)).apply()
    }

    fun portraitLayoutMode(context: Context): Int =
        prefs(context).getInt(KEY_PORTRAIT_LAYOUT, PORTRAIT_LAYOUT_LIVE_CHAT).coerceIn(0, 5)
    fun setPortraitLayoutMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_PORTRAIT_LAYOUT, mode.coerceIn(0, 5)).apply()
    }

    fun voiceAlpha(context: Context, isPortrait: Boolean = false): Float =
        prefs(context).getFloat(keyFor(KEY_VOICE_ALPHA, isPortrait), 0.88f).coerceIn(0.25f, 1.0f)
    fun setVoiceAlpha(context: Context, v: Float, isPortrait: Boolean = false) {
        prefs(context).edit().putFloat(keyFor(KEY_VOICE_ALPHA, isPortrait), v.coerceIn(0.25f, 1.0f)).apply()
    }
}

/**
 * Shared fast timestamp-accurate frame extractor for seek-bar live preview bubbles.
 * - Keeps ONE reusable MediaMetadataRetriever open for the active direct stream URL (no repeated TLS/open lag!)
 * - Uses 1-second LRU caching so scrubbing back & forth is instantaneous
 * - Supports YouTube Storyboard sprite sheets so WebView-only YouTube videos also show exact timestamp frames
 * - NEVER returns the currently playing VideoView/TextureView frame when scrubbing to another timestamp
 */
internal object SeekPreviewFrameEngine {
    private val retrieverMutex = Mutex()
    private val frameCache = LruCache<Int, Bitmap>(128)
    private val frameKeysLock = Any()
    private val frameBucketKeys = HashSet<Int>()
    private var activeRetriever: MediaMetadataRetriever? = null
    @Volatile private var activeStreamUrl: String = ""
    @Volatile private var activeStreamFailedUntilMs: Long = 0L

    private val hlsMutex = Mutex()
    @Volatile private var cachedHlsPlaylistUrl: String = ""
    @Volatile private var cachedHlsSegments: List<HlsPreviewSegment> = emptyList()
    @Volatile private var cachedHlsInitUrl: String = ""
    private val hlsSegBytesCache = LruCache<String, ByteArray>(8)
    private val hlsInitBytesCache = mutableMapOf<String, ByteArray>()
    private val hlsKeyBytesCache = mutableMapOf<String, ByteArray>()

    // Persistent HTTP/2 + Keep-Alive client so segment/manifest fetches reuse the warm TCP/TLS socket (5x-10x faster!)
    private val previewHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var activePrefetchJob: Job? = null
    @Volatile private var prefetchedStreamUrl: String = ""

    private data class HlsPreviewSegment(
        val url: String,
        val startSec: Float,
        val durationSec: Float,
        val keyUrl: String = "",
        val keyIvHex: String = "",
        val mediaSeq: Long = 0L
    )

    private val storyboardMutex = Mutex()
    private var cachedStoryboardVideoId: String = ""
    private var cachedStoryboardSpec: ParsedStoryboard? = null
    private val storyboardSheetCache = LruCache<Int, Bitmap>(12)
    private val storyboardTileCache = LruCache<Int, Bitmap>(64)

    private data class ParsedStoryboard(
        val baseUrl: String,
        val width: Int,
        val height: Int,
        val totalFrames: Int,
        val cols: Int,
        val rows: Int,
        val intervalMs: Long,
        val sigh: String
    )

    private fun releaseRetrieverLocked() {
        try { activeRetriever?.release() } catch (_: Throwable) {}
        activeRetriever = null
    }

    private fun putCachedFrame(streamUrl: String, bucketSec: Int, bitmap: Bitmap) {
        if (activeStreamUrl != streamUrl || bitmap.isRecycled) return
        frameCache.put(bucketSec, bitmap)
        synchronized(frameKeysLock) {
            frameBucketKeys.add(bucketSec)
        }
    }

    private fun clearFrameCache() {
        try { frameCache.evictAll() } catch (_: Throwable) {}
        synchronized(frameKeysLock) {
            frameBucketKeys.clear()
        }
    }

    /**
     * Ultra-fast (<1ms) synchronous lookup for an exact or nearest already-decoded frame.
     * Guarantees the seek preview bubble shows an actual frame immediately on the first drag pixel!
     */
    fun findNearestCachedFrame(rawUrl: String, targetSec: Float, maxDeltaSec: Int = 90): Bitmap? {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank() || activeStreamUrl != cleanUrl) return null
        val targetBucket = targetSec.toInt().coerceAtLeast(0)
        frameCache.get(targetBucket)?.let { exact ->
            if (!exact.isRecycled) return exact
        }
        val closestKey = synchronized(frameKeysLock) {
            var bestKey = -1
            var bestDist = Int.MAX_VALUE
            for (k in frameBucketKeys) {
                val d = abs(k - targetBucket)
                if (d < bestDist && d <= maxDeltaSec) {
                    val bmp = frameCache.get(k)
                    if (bmp != null && !bmp.isRecycled) {
                        bestDist = d
                        bestKey = k
                    }
                }
            }
            bestKey
        }
        return if (closestKey >= 0) frameCache.get(closestKey)?.takeIf { !it.isRecycled } else null
    }

    fun findNearestCachedFrameForActiveStream(targetSec: Float, maxDeltaSec: Int = 240): Bitmap? {
        val url = activeStreamUrl
        if (url.isBlank()) return null
        return findNearestCachedFrame(url, targetSec, maxDeltaSec)
    }

    fun cancelPrefetch() {
        activePrefetchJob?.cancel()
        activePrefetchJob = null
    }

    /**
     * Proactively warms the HLS manifest / direct retriever AND pre-decodes 14 timeline keyframes
     * in the background as soon as a VOD M3U/movie stream starts playing.
     */
    fun prefetchTimelineStoryboards(
        context: Context?,
        rawUrl: String,
        userAgent: String,
        durationSec: Float
    ) {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank() || durationSec < 4f) return
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return
        if (prefetchedStreamUrl == cleanUrl && activePrefetchJob?.isActive == true) return
        prefetchedStreamUrl = cleanUrl
        activePrefetchJob?.cancel()
        activePrefetchJob = prefetchScope.launch {
            try {
                // Sample 14 evenly-distributed points (prioritize key points across timeline first!)
                val safeDur = durationSec.coerceAtLeast(4f)
                val orderFracs = listOf(
                    0.05f, 0.25f, 0.50f, 0.75f, 0.90f,
                    0.12f, 0.37f, 0.62f, 0.82f,
                    0.18f, 0.31f, 0.44f, 0.56f, 0.69f
                )
                val lower = cleanUrl.lowercase()
                val looksLikeHls = lower.contains(".m3u8") || lower.contains("m3u8") || lower.contains("/hls/")
                if (looksLikeHls) {
                    // Warm manifest + lowest-bitrate variant immediately
                    hlsMutex.withLock {
                        if (cachedHlsPlaylistUrl != cleanUrl) {
                            cachedHlsPlaylistUrl = cleanUrl
                            cachedHlsSegments = emptyList()
                            cachedHlsInitUrl = ""
                            hlsSegBytesCache.evictAll()
                            hlsInitBytesCache.clear()
                            hlsKeyBytesCache.clear()
                            if (activeStreamUrl != cleanUrl) {
                                activeStreamUrl = cleanUrl
                                clearFrameCache()
                            }
                        }
                        if (cachedHlsSegments.isEmpty()) {
                            val parsed = loadHlsSegmentsLocked(cleanUrl, userAgent)
                            cachedHlsInitUrl = parsed.first
                            cachedHlsSegments = parsed.second
                        }
                    }
                }
                for (frac in orderFracs) {
                    if (!isActive || prefetchedStreamUrl != cleanUrl) break
                    val sec = (safeDur * frac).coerceIn(0f, (safeDur - 1f).coerceAtLeast(0f))
                    val bucket = sec.toInt().coerceAtLeast(0)
                    if (activeStreamUrl == cleanUrl && frameCache.get(bucket)?.let { !it.isRecycled } == true) {
                        continue
                    }
                    getFrameFromStream(context, cleanUrl, userAgent, sec)
                    delay(140L) // gentle pacing so video playback bandwidth stays 100% smooth
                }
            } catch (_: Throwable) {
                // background warmup is best-effort
            }
        }
    }

    private fun resolveRelativeUrl(baseUrl: String, ref: String): String {
        val trimmed = ref.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
        return try {
            URI(baseUrl).resolve(trimmed).toString()
        } catch (_: Throwable) {
            trimmed
        }
    }

    private fun buildOriginHeader(urlStr: String): String? {
        return try {
            val u = URI(urlStr)
            val scheme = u.scheme ?: return null
            val host = u.host ?: return null
            val port = if (u.port > 0) ":${u.port}" else ""
            "$scheme://$host$port"
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchUrlBytes(
        urlStr: String,
        userAgent: String,
        maxBytes: Int = 12 * 1024 * 1024,
        connectTimeoutMs: Int = 4000,
        readTimeoutMs: Int = 6000
    ): Pair<String, ByteArray>? {
        val current = urlStr.trim()
        val ua = userAgent.ifBlank { "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/134.0.0.0 Mobile Safari/537.36" }
        val origin = buildOriginHeader(current)
        // Primary fast path: pooled OkHttp keep-alive / HTTP/2
        try {
            val reqBuilder = Request.Builder()
                .url(current)
                .header("User-Agent", ua)
                .header("Accept", "*/*")
            if (!origin.isNullOrBlank()) {
                reqBuilder.header("Referer", "$origin/")
                reqBuilder.header("Origin", origin)
            }
            previewHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val cl = body.contentLength()
                if (cl > maxBytes) return null
                val finalUrl = resp.request.url.toString()
                val out = java.io.ByteArrayOutputStream(if (cl > 0 && cl < 4_000_000) cl.toInt() else 64 * 1024)
                val buf = ByteArray(32 * 1024)
                var total = 0
                body.byteStream().use { ins ->
                    while (true) {
                        val r = ins.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > maxBytes) return null
                        out.write(buf, 0, r)
                    }
                }
                return finalUrl to out.toByteArray()
            }
        } catch (_: Throwable) {
            // Fallback to HttpURLConnection only if OkHttp hit an unusual server quirk
        }
        var cur = current
        for (hop in 0 until 5) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(cur).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("User-Agent", ua)
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Accept-Encoding", "identity")
                    if (!origin.isNullOrBlank()) {
                        setRequestProperty("Referer", "$origin/")
                        setRequestProperty("Origin", origin)
                    }
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    if (loc.isBlank()) return null
                    cur = resolveRelativeUrl(cur, loc)
                    continue
                }
                if (code !in 200..299) return null
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(24 * 1024)
                var total = 0
                conn.inputStream.use { ins ->
                    while (true) {
                        val r = ins.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > maxBytes) return null
                        out.write(buf, 0, r)
                    }
                }
                return cur to out.toByteArray()
            } catch (_: Throwable) {
                return null
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun decryptAes128Segment(bytes: ByteArray, keyBytes: ByteArray, ivHex: String, mediaSeq: Long): ByteArray? {
        return runCatching {
            val iv = ByteArray(16)
            val cleanHex = ivHex.removePrefix("0x").removePrefix("0X").trim()
            if (cleanHex.length == 32) {
                for (k in 0 until 16) {
                    iv[k] = cleanHex.substring(k * 2, k * 2 + 2).toInt(16).toByte()
                }
            } else {
                var s = mediaSeq
                for (k in 15 downTo 8) {
                    iv[k] = (s and 0xFFL).toByte()
                    s = s shr 8
                }
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
            cipher.doFinal(bytes)
        }.getOrNull()
    }

    private fun loadHlsSegmentsLocked(manifestUrl: String, userAgent: String, depth: Int = 0): Pair<String, List<HlsPreviewSegment>> {
        if (depth > 3) return "" to emptyList()
        val fetched = fetchUrlBytes(manifestUrl, userAgent, maxBytes = 3 * 1024 * 1024) ?: return "" to emptyList()
        val finalUrl = fetched.first
        val text = fetched.second.toString(Charsets.UTF_8)
        if (!text.contains("#EXTM3U")) return "" to emptyList()

        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // Master playlist: pick lowest-bandwidth variant so seek preview loads in milliseconds!
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF:") }) {
            var bestBw = Long.MAX_VALUE
            var bestUri = ""
            var i = 0
            while (i < lines.size) {
                val ln = lines[i]
                if (ln.startsWith("#EXT-X-STREAM-INF:")) {
                    val bwMatch = Regex("BANDWIDTH=(\\d+)").find(ln)
                    val bw = bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 500_000L
                    var j = i + 1
                    while (j < lines.size && lines[j].startsWith("#")) j++
                    val nextUri = lines.getOrNull(j).orEmpty()
                    if (nextUri.isNotBlank() && !nextUri.startsWith("#") && bw < bestBw) {
                        bestBw = bw
                        bestUri = resolveRelativeUrl(finalUrl, nextUri)
                    }
                    i = j
                }
                i++
            }
            if (bestUri.isNotBlank()) {
                return loadHlsSegmentsLocked(bestUri, userAgent, depth + 1)
            }
            return "" to emptyList()
        }

        // Media playlist: parse #EXT-X-MAP, #EXT-X-KEY (AES-128), #EXT-X-MEDIA-SEQUENCE, and #EXTINF durations
        var initUrl = ""
        var activeKeyUrl = ""
        var activeKeyIv = ""
        var mediaSeq = 0L
        val segments = ArrayList<HlsPreviewSegment>(512)
        var accSec = 0f
        var pendingDur = -1f
        for (ln in lines) {
            when {
                ln.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSeq = ln.removePrefix("#EXT-X-MEDIA-SEQUENCE:").trim().toLongOrNull() ?: 0L
                }
                ln.startsWith("#EXT-X-MAP:") -> {
                    val m = Regex("URI=\"([^\"]+)\"").find(ln)
                    if (m != null) initUrl = resolveRelativeUrl(finalUrl, m.groupValues[1])
                }
                ln.startsWith("#EXT-X-KEY:") -> {
                    if (ln.contains("METHOD=NONE", ignoreCase = true)) {
                        activeKeyUrl = ""
                        activeKeyIv = ""
                    } else if (ln.contains("METHOD=AES-128", ignoreCase = true)) {
                        val uMatch = Regex("URI=\"([^\"]+)\"").find(ln)
                        val ivMatch = Regex("IV=(0x[0-9a-fA-F]+)").find(ln)
                        activeKeyUrl = uMatch?.groupValues?.getOrNull(1)?.let { resolveRelativeUrl(finalUrl, it) }.orEmpty()
                        activeKeyIv = ivMatch?.groupValues?.getOrNull(1).orEmpty()
                    }
                }
                ln.startsWith("#EXTINF:") -> {
                    val dStr = ln.removePrefix("#EXTINF:").substringBefore(",").trim()
                    pendingDur = dStr.toFloatOrNull()?.coerceAtLeast(0.1f) ?: -1f
                }
                !ln.startsWith("#") && pendingDur > 0f -> {
                    val segUrl = resolveRelativeUrl(finalUrl, ln)
                    segments.add(
                        HlsPreviewSegment(
                            url = segUrl,
                            startSec = accSec,
                            durationSec = pendingDur,
                            keyUrl = activeKeyUrl,
                            keyIvHex = activeKeyIv,
                            mediaSeq = mediaSeq
                        )
                    )
                    accSec += pendingDur
                    pendingDur = -1f
                    mediaSeq++
                }
            }
        }
        return initUrl to segments
    }

    private fun extractFrameWithRetriever(mmr: MediaMetadataRetriever, localOffsetUs: Long): Bitmap? {
        // Fast hardware I-frame decode first (OPTION_CLOSEST_SYNC avoids slow software full-GOP scan!)
        val candidates = listOf(
            {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    mmr.getScaledFrameAtTime(localOffsetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 90)
                } else {
                    mmr.getFrameAtTime(localOffsetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            },
            { mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_NEXT_SYNC) },
            { mmr.getFrameAtTime(-1L) }
        )
        for (attempt in candidates) {
            val raw = runCatching { attempt() }.getOrNull() ?: continue
            if (!raw.isRecycled && raw.width > 0 && raw.height > 0) {
                return if (raw.width > 192 || raw.height > 128) {
                    runCatching { Bitmap.createScaledBitmap(raw, 160, 90, true) }.getOrDefault(raw)
                } else {
                    raw
                }
            }
        }
        return null
    }

    private suspend fun getFrameFromHlsPlaylist(
        context: Context?,
        playlistUrl: String,
        userAgent: String,
        targetSec: Float
    ): Bitmap? = withContext(Dispatchers.IO) {
        val bucketSec = targetSec.toInt().coerceAtLeast(0)
        if (activeStreamUrl == playlistUrl) {
            frameCache.get(bucketSec)?.let { cached ->
                if (!cached.isRecycled) return@withContext cached
            }
        }
        val (initUrl, segs) = hlsMutex.withLock {
            if (cachedHlsPlaylistUrl != playlistUrl) {
                cachedHlsPlaylistUrl = playlistUrl
                cachedHlsSegments = emptyList()
                cachedHlsInitUrl = ""
                hlsSegBytesCache.evictAll()
                hlsInitBytesCache.clear()
                hlsKeyBytesCache.clear()
                if (activeStreamUrl != playlistUrl) {
                    activeStreamUrl = playlistUrl
                    clearFrameCache()
                }
            }
            if (cachedHlsSegments.isEmpty()) {
                val parsed = loadHlsSegmentsLocked(playlistUrl, userAgent)
                cachedHlsInitUrl = parsed.first
                cachedHlsSegments = parsed.second
            }
            cachedHlsInitUrl to cachedHlsSegments
        }
        if (segs.isEmpty()) return@withContext null

        val safeSec = targetSec.coerceAtLeast(0f)
        val seg = segs.firstOrNull { safeSec >= it.startSec && safeSec < (it.startSec + it.durationSec) }
            ?: segs.last()
        val localOffsetUs = ((safeSec - seg.startSec).coerceIn(0f, seg.durationSec) * 1_000_000f).toLong()

        var segBytes = hlsMutex.withLock {
            hlsSegBytesCache.get(seg.url)
        } ?: fetchUrlBytes(seg.url, userAgent, maxBytes = 12 * 1024 * 1024)?.second?.also { raw ->
            hlsMutex.withLock {
                hlsSegBytesCache.put(seg.url, raw)
            }
        } ?: return@withContext null

        if (seg.keyUrl.isNotBlank()) {
            val keyBytes = hlsMutex.withLock {
                hlsKeyBytesCache[seg.keyUrl] ?: fetchUrlBytes(seg.keyUrl, userAgent, maxBytes = 4096)?.second?.also {
                    hlsKeyBytesCache[seg.keyUrl] = it
                }
            }
            if (keyBytes != null && keyBytes.size == 16) {
                decryptAes128Segment(segBytes, keyBytes, seg.keyIvHex, seg.mediaSeq)?.let { dec ->
                    segBytes = dec
                }
            }
        }

        val initBytes = if (initUrl.isNotBlank()) {
            hlsMutex.withLock {
                hlsInitBytesCache[initUrl] ?: fetchUrlBytes(initUrl, userAgent, maxBytes = 2 * 1024 * 1024)?.second?.also {
                    hlsInitBytesCache[initUrl] = it
                }
            }
        } else null

        val cacheDir = context?.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val looksLikeMp4 = initBytes != null || seg.url.lowercase().substringBefore('?').let {
            it.endsWith(".m4s") || it.endsWith(".mp4")
        }
        val ext = if (looksLikeMp4) ".mp4" else ".ts"
        val tmpFile = File(cacheDir, "seek_prev_${System.nanoTime()}$ext")
        var mmr: MediaMetadataRetriever? = null
        try {
            FileOutputStream(tmpFile).use { fos ->
                if (initBytes != null) fos.write(initBytes)
                fos.write(segBytes)
            }
            val retriever1 = MediaMetadataRetriever()
            mmr = retriever1
            val openedByPath = runCatching { retriever1.setDataSource(tmpFile.absolutePath); true }.getOrDefault(false)
            if (!openedByPath) {
                FileInputStream(tmpFile).use { fis ->
                    retriever1.setDataSource(fis.fd)
                }
            }
            var rawFrame: Bitmap? = extractFrameWithRetriever(retriever1, localOffsetUs)
            if (rawFrame == null && openedByPath) {
                runCatching { retriever1.release() }
                val retriever2 = MediaMetadataRetriever()
                mmr = retriever2
                FileInputStream(tmpFile).use { fis ->
                    retriever2.setDataSource(fis.fd)
                    rawFrame = extractFrameWithRetriever(retriever2, localOffsetUs)
                }
            }
            val finalFrame = rawFrame
            if (finalFrame != null && activeStreamUrl == playlistUrl) {
                putCachedFrame(playlistUrl, bucketSec, finalFrame)
            }
            finalFrame
        } catch (_: Throwable) {
            null
        } finally {
            try { mmr?.release() } catch (_: Throwable) {}
            try { if (tmpFile.exists()) tmpFile.delete() } catch (_: Throwable) {}
        }
    }

    /**
     * Unified entry point for M3U, Movies, and TV seek-bar live previews:
     * handles HLS (.m3u8) VOD playlists (incl. master/fMP4/TS/AES-128) AND direct HTTP VOD streams seamlessly.
     */
    suspend fun getFrameFromStream(
        context: Context?,
        rawUrl: String,
        userAgent: String,
        targetSec: Float
    ): Bitmap? {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank() || (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://"))) {
            return null
        }
        val lower = cleanUrl.lowercase()
        val looksLikeHls = lower.contains(".m3u8") || lower.contains("m3u8") || lower.contains("/hls/")
        if (looksLikeHls) {
            val hlsFrame = getFrameFromHlsPlaylist(context, cleanUrl, userAgent, targetSec)
            if (hlsFrame != null && !hlsFrame.isRecycled) return hlsFrame
        }
        val direct = getFrameFromDirectStream(cleanUrl, userAgent, targetSec)
        if (direct != null && !direct.isRecycled) return direct
        // If URL lacked .m3u8 suffix (common in IPTV/Xtream proxy URLs), probe it as an HLS playlist once!
        if (!looksLikeHls && !lower.substringBefore('?').endsWith(".mp4") && !lower.substringBefore('?').endsWith(".mkv")) {
            return getFrameFromHlsPlaylist(context, cleanUrl, userAgent, targetSec)
        }
        return null
    }

    suspend fun getFrameFromDirectStream(
        rawUrl: String,
        userAgent: String,
        targetSec: Float
    ): Bitmap? {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank() || (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://"))) {
            return null
        }
        val bucketSec = targetSec.toInt().coerceAtLeast(0)
        val nowMs = System.currentTimeMillis()
        if (activeStreamUrl == cleanUrl) {
            frameCache.get(bucketSec)?.let { cached ->
                if (!cached.isRecycled) return cached
            }
            if (nowMs < activeStreamFailedUntilMs) return null
        }
        return withContext(Dispatchers.IO) {
            retrieverMutex.withLock {
                if (activeStreamUrl != cleanUrl) {
                    releaseRetrieverLocked()
                    activeStreamUrl = cleanUrl
                    activeStreamFailedUntilMs = 0L
                    clearFrameCache()
                }
                frameCache.get(bucketSec)?.let { cached ->
                    if (!cached.isRecycled) return@withLock cached
                }
                if (System.currentTimeMillis() < activeStreamFailedUntilMs) return@withLock null
                try {
                    val retriever = activeRetriever ?: MediaMetadataRetriever().also { r ->
                        val headers = hashMapOf(
                            "User-Agent" to userAgent.ifBlank { "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/134.0.0.0 Mobile Safari/537.36" }
                        )
                        buildOriginHeader(cleanUrl)?.let { origin ->
                            headers["Referer"] = "$origin/"
                        }
                        try {
                            r.setDataSource(cleanUrl, headers)
                        } catch (_: Throwable) {
                            r.setDataSource(cleanUrl, emptyMap<String, String>())
                        }
                        activeRetriever = r
                    }
                    val timeUs = (bucketSec.toLong() * 1_000_000L).coerceAtLeast(0L)
                    val frame = extractFrameWithRetriever(retriever, timeUs)
                    if (frame != null && activeStreamUrl == cleanUrl) {
                        putCachedFrame(cleanUrl, bucketSec, frame)
                    }
                    frame
                } catch (_: Throwable) {
                    releaseRetrieverLocked()
                    activeStreamFailedUntilMs = System.currentTimeMillis() + 1_800L
                    null
                }
            }
        }
    }

    private fun parseYouTubeStoryboardSpec(rawSpec: String): ParsedStoryboard? {
        return try {
            val parts = rawSpec.split("|")
            if (parts.size < 2) return null
            val baseTemplate = parts[0].replace("\\/", "/")
            // Pick highest usable storyboard level (usually L2 or L1)
            val chosenIdx = when {
                parts.size >= 4 -> 3 // L2 (larger clear tiles)
                parts.size >= 3 -> 2 // L1
                else -> 1            // L0
            }
            val levelParts = parts[chosenIdx].split("#")
            if (levelParts.size < 8) return null
            val w = levelParts[0].toIntOrNull() ?: return null
            val h = levelParts[1].toIntOrNull() ?: return null
            val total = levelParts[2].toIntOrNull() ?: return null
            val cols = levelParts[3].toIntOrNull() ?: return null
            val rows = levelParts[4].toIntOrNull() ?: return null
            val intervalMs = levelParts[5].toLongOrNull() ?: 0L
            val nameTpl = levelParts[6]
            val sigh = levelParts[7]
            if (w <= 0 || h <= 0 || cols <= 0 || rows <= 0 || total <= 0) return null
            val levelNum = chosenIdx - 1
            val urlPattern = baseTemplate
                .replace("\$L", levelNum.toString())
                .replace("\$N", nameTpl)
            ParsedStoryboard(
                baseUrl = urlPattern,
                width = w,
                height = h,
                totalFrames = total,
                cols = cols,
                rows = rows,
                intervalMs = intervalMs,
                sigh = sigh
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchYouTubeStoryboardSpec(videoId: String): ParsedStoryboard? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://www.youtube.com/watch?v=$videoId&hl=en")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4500
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Cookie", "CONSENT=YES+cb")
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val key = "\"playerStoryboardSpecRenderer\":{\"spec\":\""
            val start = body.indexOf(key)
            if (start < 0) return null
            val valStart = start + key.length
            val valEnd = body.indexOf("\"", valStart)
            if (valEnd <= valStart) return null
            val raw = body.substring(valStart, valEnd)
                .replace("\\u0026", "&")
                .replace("\\/", "/")
            parseYouTubeStoryboardSpec(raw)
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    suspend fun getYouTubeStoryboardTile(
        videoId: String,
        targetSec: Float,
        durationSec: Float
    ): Bitmap? {
        val cleanId = videoId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "").take(16)
        if (cleanId.isBlank()) return null
        return withContext(Dispatchers.IO) {
            val spec = storyboardMutex.withLock {
                if (cachedStoryboardVideoId != cleanId) {
                    cachedStoryboardVideoId = cleanId
                    cachedStoryboardSpec = null
                    try { storyboardSheetCache.evictAll() } catch (_: Throwable) {}
                    try { storyboardTileCache.evictAll() } catch (_: Throwable) {}
                }
                cachedStoryboardSpec ?: fetchYouTubeStoryboardSpec(cleanId)?.also {
                    cachedStoryboardSpec = it
                }
            } ?: return@withContext null

            val frameIndex = if (spec.intervalMs > 0L) {
                ((targetSec.coerceAtLeast(0f) * 1000f) / spec.intervalMs).toInt()
            } else if (durationSec > 1f) {
                ((targetSec / durationSec).coerceIn(0f, 1f) * (spec.totalFrames - 1)).toInt()
            } else {
                0
            }.coerceIn(0, (spec.totalFrames - 1).coerceAtLeast(0))

            storyboardTileCache.get(frameIndex)?.let { cachedTile ->
                if (!cachedTile.isRecycled) return@withContext cachedTile
            }

            val perSheet = (spec.cols * spec.rows).coerceAtLeast(1)
            val sheetIndex = frameIndex / perSheet
            val indexInSheet = frameIndex % perSheet
            val col = indexInSheet % spec.cols
            val row = indexInSheet / spec.cols

            val sheetBmp = storyboardSheetCache.get(sheetIndex)?.takeIf { !it.isRecycled } ?: run {
                var conn: HttpURLConnection? = null
                try {
                    val sheetUrl = spec.baseUrl.replace("\$M", sheetIndex.toString()) +
                        (if (spec.baseUrl.contains("?")) "&sigh=" else "?sigh=") + spec.sigh
                    conn = (URL(sheetUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3500
                        readTimeout = 4000
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/134.0.0.0 Mobile Safari/537.36")
                    }
                    if (conn.responseCode !in 200..299) return@run null
                    val decoded = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    if (decoded != null && cachedStoryboardVideoId == cleanId) {
                        storyboardSheetCache.put(sheetIndex, decoded)
                    }
                    decoded
                } catch (_: Throwable) {
                    null
                } finally {
                    try { conn?.disconnect() } catch (_: Throwable) {}
                }
            } ?: return@withContext null

            try {
                val tileW = spec.width.coerceAtMost(sheetBmp.width)
                val tileH = spec.height.coerceAtMost(sheetBmp.height)
                val x = (col * tileW).coerceIn(0, (sheetBmp.width - tileW).coerceAtLeast(0))
                val y = (row * tileH).coerceIn(0, (sheetBmp.height - tileH).coerceAtLeast(0))
                val tile = Bitmap.createBitmap(sheetBmp, x, y, tileW, tileH)
                if (cachedStoryboardVideoId == cleanId) {
                    storyboardTileCache.put(frameIndex, tile)
                }
                tile
            } catch (_: Throwable) {
                null
            }
        }
    }
}

internal data class FullscreenSearchResultItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val thumbnailUrl: String = "",
    val isCurrent: Boolean = false
)

private data class SharedHudChatItem(
    val msg: YouTubeChatMessage,
    val expiresAtMs: Long,
    val fadingOut: Boolean = false
)

/**
 * Compact 1-row quick action bar directly BELOW portrait video box in Movies / TV / M3U / YouTube rooms.
 * Keeps video display 100% pure while giving instant 1-tap Fullscreen & Rotate.
 */
@Composable
internal fun SharedMediaPortraitQuickBar(
    isPlaying: Boolean,
    isMuted: Boolean,
    isExpanded: Boolean,
    isDark: Boolean,
    onFullscreenClick: () -> Unit,
    onTogglePlayPause: (() -> Unit)? = null,
    onToggleMute: () -> Unit,
    onToggleExpand: () -> Unit
) {
    val cardColor = if (isDark) DarkSurface else Color.White
    val borderColor = if (isDark) DarkBorder else Color(0xFFDBEAFE)
    val textColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onFullscreenClick,
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF2563EB).copy(alpha = if (isDark) 0.24f else 0.11f),
            border = BorderStroke(1.dp, Color(0xFF2563EB).copy(alpha = 0.45f)),
            modifier = Modifier.weight(1.25f).height(30.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = "ملء الشاشة والدوران",
                    tint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "ملء الشاشة",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = if (isDark) Color(0xFFDBEAFE) else Color(0xFF1E3A8A),
                    maxLines = 1
                )
            }
        }

        if (onTogglePlayPause != null) {
            Surface(
                onClick = onTogglePlayPause,
                shape = RoundedCornerShape(12.dp),
                color = cardColor,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier.width(42.dp).height(30.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل",
                        tint = if (isPlaying) Color(0xFF2563EB) else Color(0xFF10B981),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }

        Surface(
            onClick = onToggleMute,
            shape = RoundedCornerShape(12.dp),
            color = cardColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.width(42.dp).height(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    contentDescription = if (isMuted) "تشغيل الصوت" else "كتم الصوت",
                    tint = if (isMuted) Color(0xFFDC2626) else Color(0xFF2563EB),
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        SharedDisplayEnhancementIconButton(isDark = isDark)

        Surface(
            onClick = onToggleExpand,
            shape = RoundedCornerShape(12.dp),
            color = cardColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.width(42.dp).height(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore,
                    contentDescription = if (isExpanded) "تصغير الإطار" else "تكبير الإطار",
                    tint = textColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Customizable Draggable Live Chat Studio (Shared across ALL rooms: Portrait & Landscape)
// ═══════════════════════════════════════════════════════════════════════════════

internal enum class LiveChatFontOption(val id: String, val label: String) {
    TAJAWAL_REGULAR("tajawal_regular", "تجوال ناعم"),
    TAJAWAL_MEDIUM("tajawal_medium", "تجوال عصري"),
    TAJAWAL_BOLD("tajawal_bold", "تجوال عريض"),
    TAJAWAL_EXTRABOLD("tajawal_extrabold", "تجوال بارز"),
    TAJAWAL_BLACK("tajawal_black", "تجوال ثقيل"),
    TAJAWAL_LIGHT("tajawal_light", "تجوال رقيق"),
    SANS_SERIF("sans", "نظامي حديث"),
    SERIF("serif", "كلاسيكي أنيق"),
    MONOSPACE("mono", "رقمي هندسي"),
    CURSIVE("cursive", "فني حر");

    fun toComposeFontFamily(): FontFamily = when (this) {
        TAJAWAL_REGULAR -> FontFamily(Font(R.font.tajawal_regular))
        TAJAWAL_MEDIUM -> FontFamily(Font(R.font.tajawal_medium))
        TAJAWAL_BOLD -> FontFamily(Font(R.font.tajawal_bold))
        TAJAWAL_EXTRABOLD -> FontFamily(Font(R.font.tajawal_extrabold))
        TAJAWAL_BLACK -> FontFamily(Font(R.font.tajawal_black))
        TAJAWAL_LIGHT -> FontFamily(Font(R.font.tajawal_light))
        SANS_SERIF -> FontFamily.SansSerif
        SERIF -> FontFamily.Serif
        MONOSPACE -> FontFamily.Monospace
        CURSIVE -> FontFamily.Cursive
    }

    companion object {
        fun fromId(id: String?): LiveChatFontOption =
            entries.firstOrNull { it.id == id } ?: TAJAWAL_MEDIUM
    }
}

internal data class LiveChatStyleConfig(
    val fontOption: LiveChatFontOption = LiveChatFontOption.TAJAWAL_MEDIUM,
    val fontSizeSp: Float = 11.5f,
    val fontWeightLevel: Int = 2, // 0=Light, 1=Normal, 2=Medium, 3=SemiBold, 4=Bold
    val textColorArgb: Long = 0xFFFFFFFFL,
    val textOpacity: Float = 0.96f,
    val bgColorArgb: Long = 0xFF060B18L,
    val bgOpacity: Float = 0.34f,
    val autoHideAfter3s: Boolean = true,
    val showAvatars: Boolean = true,
    val boxWidthDp: Float = 248f,
    val boxHeightDp: Float = 148f,
    val offsetX: Float = -1f, // -1f = smart default position
    val offsetY: Float = -1f
) {
    fun resolveFontWeight(): FontWeight = when (fontWeightLevel.coerceIn(0, 4)) {
        0 -> FontWeight.Light
        1 -> FontWeight.Normal
        2 -> FontWeight.Medium
        3 -> FontWeight.SemiBold
        else -> FontWeight.Bold
    }
}

internal object LiveChatStylePrefs {
    private const val PREF_NAME = "almahala_live_chat_style_v2"
    private const val LEGACY_PREF_NAME = "almahala_live_chat_style_v1"

    private const val KEY_FONT = "font_id"
    private const val KEY_SIZE = "font_size_sp"
    private const val KEY_WEIGHT = "font_weight_lvl"
    private const val KEY_TEXT_COLOR = "text_color_argb"
    private const val KEY_TEXT_ALPHA = "text_opacity"
    private const val KEY_BG_COLOR = "bg_color_argb"
    private const val KEY_BG_ALPHA = "bg_opacity"
    private const val KEY_AUTO_HIDE_3S = "auto_hide_3s"
    private const val KEY_SHOW_AVATARS = "show_avatars"
    private const val KEY_BOX_WIDTH = "box_width_dp"
    private const val KEY_BOX_HEIGHT = "box_height_dp"
    private const val KEY_OFF_X = "off_x"
    private const val KEY_OFF_Y = "off_y"

    private const val DEFAULT_LANDSCAPE_W = 248f
    private const val DEFAULT_LANDSCAPE_H = 145f
    private const val DEFAULT_PORTRAIT_W = 292f
    private const val DEFAULT_PORTRAIT_H = 212f

    var landscapeConfigState by mutableStateOf(
        LiveChatStyleConfig(boxWidthDp = DEFAULT_LANDSCAPE_W, boxHeightDp = DEFAULT_LANDSCAPE_H)
    )
        private set

    var portraitConfigState by mutableStateOf(
        LiveChatStyleConfig(boxWidthDp = DEFAULT_PORTRAIT_W, boxHeightDp = DEFAULT_PORTRAIT_H, autoHideAfter3s = false)
    )
        private set

    @Volatile private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun legacyPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(LEGACY_PREF_NAME, Context.MODE_PRIVATE)

    private fun prefix(isLandscape: Boolean): String = if (isLandscape) "l_" else "p_"

    private fun readFromPrefs(
        p: android.content.SharedPreferences,
        pfx: String,
        defaultW: Float,
        defaultH: Float,
        defaultAutoHide: Boolean
    ): LiveChatStyleConfig = LiveChatStyleConfig(
        fontOption = LiveChatFontOption.fromId(p.getString(pfx + KEY_FONT, LiveChatFontOption.TAJAWAL_MEDIUM.id)),
        fontSizeSp = p.getFloat(pfx + KEY_SIZE, 11.5f).coerceIn(9f, 20f),
        fontWeightLevel = p.getInt(pfx + KEY_WEIGHT, 2).coerceIn(0, 4),
        textColorArgb = p.getLong(pfx + KEY_TEXT_COLOR, 0xFFFFFFFFL),
        textOpacity = p.getFloat(pfx + KEY_TEXT_ALPHA, 0.96f).coerceIn(0.35f, 1.0f),
        bgColorArgb = p.getLong(pfx + KEY_BG_COLOR, 0xFF060B18L),
        bgOpacity = p.getFloat(pfx + KEY_BG_ALPHA, 0.34f).coerceIn(0.0f, 0.90f),
        autoHideAfter3s = p.getBoolean(pfx + KEY_AUTO_HIDE_3S, defaultAutoHide),
        showAvatars = p.getBoolean(pfx + KEY_SHOW_AVATARS, true),
        boxWidthDp = p.getFloat(pfx + KEY_BOX_WIDTH, defaultW).coerceIn(150f, 440f),
        boxHeightDp = p.getFloat(pfx + KEY_BOX_HEIGHT, defaultH).coerceIn(88f, 480f),
        offsetX = p.getFloat(pfx + KEY_OFF_X, -1f),
        offsetY = p.getFloat(pfx + KEY_OFF_Y, -1f)
    )

    private fun writeToPrefs(
        p: android.content.SharedPreferences,
        pfx: String,
        next: LiveChatStyleConfig
    ) {
        p.edit()
            .putString(pfx + KEY_FONT, next.fontOption.id)
            .putFloat(pfx + KEY_SIZE, next.fontSizeSp.coerceIn(9f, 20f))
            .putInt(pfx + KEY_WEIGHT, next.fontWeightLevel.coerceIn(0, 4))
            .putLong(pfx + KEY_TEXT_COLOR, next.textColorArgb)
            .putFloat(pfx + KEY_TEXT_ALPHA, next.textOpacity.coerceIn(0.35f, 1.0f))
            .putLong(pfx + KEY_BG_COLOR, next.bgColorArgb)
            .putFloat(pfx + KEY_BG_ALPHA, next.bgOpacity.coerceIn(0.0f, 0.90f))
            .putBoolean(pfx + KEY_AUTO_HIDE_3S, next.autoHideAfter3s)
            .putBoolean(pfx + KEY_SHOW_AVATARS, next.showAvatars)
            .putFloat(pfx + KEY_BOX_WIDTH, next.boxWidthDp.coerceIn(150f, 440f))
            .putFloat(pfx + KEY_BOX_HEIGHT, next.boxHeightDp.coerceIn(88f, 480f))
            .putFloat(pfx + KEY_OFF_X, next.offsetX)
            .putFloat(pfx + KEY_OFF_Y, next.offsetY)
            .apply()
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        val hasV2 = p.contains("l_$KEY_FONT") || p.contains("p_$KEY_FONT")
        if (!hasV2) {
            // Migrate existing v1 style cleanly into Landscape; give Portrait clean independent defaults
            val lp = legacyPrefs(context)
            if (lp.contains(KEY_FONT)) {
                val base = readFromPrefs(lp, "", DEFAULT_LANDSCAPE_W, DEFAULT_LANDSCAPE_H, true)
                val migratedLandscape = base.copy(
                    offsetX = lp.getFloat("landscape_off_x", -1f),
                    offsetY = lp.getFloat("landscape_off_y", -1f)
                )
                val migratedPortrait = base.copy(
                    boxWidthDp = DEFAULT_PORTRAIT_W,
                    boxHeightDp = DEFAULT_PORTRAIT_H,
                    autoHideAfter3s = false,
                    offsetX = lp.getFloat("portrait_off_x", -1f),
                    offsetY = lp.getFloat("portrait_off_y", -1f)
                )
                landscapeConfigState = migratedLandscape
                portraitConfigState = migratedPortrait
                writeToPrefs(p, prefix(true), migratedLandscape)
                writeToPrefs(p, prefix(false), migratedPortrait)
                return
            }
        }
        landscapeConfigState = readFromPrefs(p, prefix(true), DEFAULT_LANDSCAPE_W, DEFAULT_LANDSCAPE_H, true)
        portraitConfigState = readFromPrefs(p, prefix(false), DEFAULT_PORTRAIT_W, DEFAULT_PORTRAIT_H, false)
    }

    fun configFor(isLandscape: Boolean): LiveChatStyleConfig =
        if (isLandscape) landscapeConfigState else portraitConfigState

    fun update(context: Context, isLandscape: Boolean, transform: (LiveChatStyleConfig) -> LiveChatStyleConfig) {
        ensureLoaded(context)
        val cur = configFor(isLandscape)
        val next = transform(cur).let {
            it.copy(
                fontSizeSp = it.fontSizeSp.coerceIn(9f, 20f),
                fontWeightLevel = it.fontWeightLevel.coerceIn(0, 4),
                textOpacity = it.textOpacity.coerceIn(0.35f, 1.0f),
                bgOpacity = it.bgOpacity.coerceIn(0.0f, 0.90f),
                boxWidthDp = it.boxWidthDp.coerceIn(150f, 440f),
                boxHeightDp = it.boxHeightDp.coerceIn(88f, 480f)
            )
        }
        if (isLandscape) landscapeConfigState = next else portraitConfigState = next
        writeToPrefs(prefs(context), prefix(isLandscape), next)
    }

    fun resetPosition(context: Context, isLandscape: Boolean) {
        update(context, isLandscape) { cur -> cur.copy(offsetX = -1f, offsetY = -1f) }
    }

    fun resetSizeAndPosition(context: Context, isLandscape: Boolean) {
        val defW = if (isLandscape) DEFAULT_LANDSCAPE_W else DEFAULT_PORTRAIT_W
        val defH = if (isLandscape) DEFAULT_LANDSCAPE_H else DEFAULT_PORTRAIT_H
        update(context, isLandscape) { cur ->
            cur.copy(boxWidthDp = defW, boxHeightDp = defH, offsetX = -1f, offsetY = -1f)
        }
    }

    fun copyFromOtherOrientation(context: Context, targetIsLandscape: Boolean) {
        ensureLoaded(context)
        val source = configFor(!targetIsLandscape)
        update(context, targetIsLandscape) { target ->
            source.copy(
                boxWidthDp = target.boxWidthDp,
                boxHeightDp = target.boxHeightDp,
                offsetX = target.offsetX,
                offsetY = target.offsetY
            )
        }
    }

    fun resetDefaults(context: Context, isLandscape: Boolean) {
        val cur = configFor(isLandscape)
        val defW = if (isLandscape) DEFAULT_LANDSCAPE_W else DEFAULT_PORTRAIT_W
        val defH = if (isLandscape) DEFAULT_LANDSCAPE_H else DEFAULT_PORTRAIT_H
        update(context, isLandscape) {
            LiveChatStyleConfig(
                boxWidthDp = defW,
                boxHeightDp = defH,
                autoHideAfter3s = isLandscape,
                offsetX = cur.offsetX,
                offsetY = cur.offsetY
            )
        }
    }
}

/**
 * Borderless, lightly shaded, freely draggable live chat overlay box for BOTH Portrait & Landscape fullscreen.
 * - Supports 3-second auto-fade per message OR permanent finger-scrollable message history.
 * - Smart default position always stays safely clear of Games Room controller buttons.
 */
@Composable
internal fun SharedDraggableLiveChatBox(
    roomUsers: List<YouTubeRoomUser>,
    chatMessages: List<YouTubeChatMessage>,
    isLandscape: Boolean,
    avoidBottomGamepad: Boolean,
    rootWidthPx: Int,
    rootHeightPx: Int,
    defaultBottomReserveDp: Dp = 64.dp,
    defaultTopReserveDp: Dp = 54.dp,
    showEmptyHint: Boolean = false,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) { LiveChatStylePrefs.ensureLoaded(context) }
    val cfg = LiveChatStylePrefs.configFor(isLandscape)

    val visibleTimedItems = remember { mutableStateListOf<SharedHudChatItem>() }
    val seenIds = remember { mutableSetOf<String>() }
    var seeded by remember { mutableStateOf(false) }
    val latestMsgId = chatMessages.lastOrNull()?.id

    LaunchedEffect(chatMessages.size, latestMsgId, cfg.autoHideAfter3s) {
        val now = System.currentTimeMillis()
        if (!seeded) {
            seeded = true
            if (chatMessages.size > 1 || chatMessages.firstOrNull()?.sender == "النظام") {
                chatMessages.forEach { seenIds.add(it.id) }
                return@LaunchedEffect
            }
        }
        var added = false
        for (m in chatMessages.takeLast(8)) {
            if (seenIds.add(m.id)) {
                if (!m.id.startsWith("sys_") && m.sender != "النظام" && m.text.isNotBlank()) {
                    visibleTimedItems.add(SharedHudChatItem(msg = m, expiresAtMs = now + 3_000L))
                    added = true
                }
            }
        }
        if (added) {
            while (visibleTimedItems.size > 6) {
                visibleTimedItems.removeAt(0)
            }
        }
    }

    LaunchedEffect(cfg.autoHideAfter3s) {
        if (!cfg.autoHideAfter3s) return@LaunchedEffect
        while (true) {
            delay(220L)
            val now = System.currentTimeMillis()
            if (visibleTimedItems.isNotEmpty()) {
                for (i in visibleTimedItems.indices) {
                    val item = visibleTimedItems[i]
                    if (!item.fadingOut && item.expiresAtMs - now <= 360L) {
                        visibleTimedItems[i] = item.copy(fadingOut = true)
                    }
                }
                visibleTimedItems.removeAll { it.expiresAtMs <= now }
            }
        }
    }

    val permanentMsgs = remember(chatMessages.size, latestMsgId) {
        chatMessages.filter { !it.id.startsWith("sys_") && it.sender != "النظام" && it.text.isNotBlank() }.takeLast(60)
    }

    val hasMessagesToShow = if (cfg.autoHideAfter3s) {
        visibleTimedItems.isNotEmpty()
    } else {
        permanentMsgs.isNotEmpty() || showEmptyHint
    }
    if (!hasMessagesToShow) return

    var boxW by remember { mutableIntStateOf(0) }
    var boxH by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    var activeResizeEdge by remember { mutableStateOf<String?>(null) } // "LEFT" | "RIGHT" | "BOTTOM"

    val rootWdp = if (rootWidthPx > 0) with(density) { rootWidthPx.toDp().value } else (if (isLandscape) 780f else 390f)
    val rootHdp = if (rootHeightPx > 0) with(density) { rootHeightPx.toDp().value } else (if (isLandscape) 380f else 780f)
    val topReserveDpF = defaultTopReserveDp.value
    val bottomReserveDpF = defaultBottomReserveDp.value

    val minWidthDp = 150f
    val maxWidthDp = (rootWdp - 12f).coerceIn(minWidthDp, 440f)
    val minHeightDp = 88f
    val maxHeightDp = (rootHdp - topReserveDpF - (if (avoidBottomGamepad) bottomReserveDpF else 16f)).coerceIn(minHeightDp, 480f)

    // Local live size during active drag for butter-smooth 60fps resizing, persisted on release
    var liveWidthDp by remember(isLandscape, cfg.boxWidthDp) { mutableFloatStateOf(cfg.boxWidthDp.coerceIn(minWidthDp, maxWidthDp)) }
    var liveHeightDp by remember(isLandscape, cfg.boxHeightDp) { mutableFloatStateOf(cfg.boxHeightDp.coerceIn(minHeightDp, maxHeightDp)) }
    LaunchedEffect(cfg.boxWidthDp, maxWidthDp, activeResizeEdge) {
        if (activeResizeEdge == null) liveWidthDp = cfg.boxWidthDp.coerceIn(minWidthDp, maxWidthDp)
    }
    LaunchedEffect(cfg.boxHeightDp, maxHeightDp, activeResizeEdge) {
        if (activeResizeEdge == null) liveHeightDp = cfg.boxHeightDp.coerceIn(minHeightDp, maxHeightDp)
    }

    val savedX = cfg.offsetX
    val savedY = cfg.offsetY
    val hasSavedPos = savedX >= 0f && savedY >= 0f

    val boxWidthPx = with(density) { liveWidthDp.dp.toPx() }
    val estHeightPx = if (boxH > 0) boxH.toFloat() else with(density) { liveHeightDp.dp.toPx() }
    val marginPx = with(density) { 8.dp.toPx() }
    val topReservePx = with(density) { defaultTopReserveDp.toPx() }
    val bottomReservePx = with(density) { defaultBottomReserveDp.toPx() }

    val defaultX = when {
        isLandscape -> marginPx
        else -> ((rootWidthPx - boxWidthPx) / 2f).coerceAtLeast(marginPx)
    }
    val defaultY = when {
        // Keep strictly clear of Games Room D-Pad / action buttons in both Landscape & Portrait!
        avoidBottomGamepad && isLandscape -> topReservePx
        avoidBottomGamepad && !isLandscape -> (rootHeightPx - estHeightPx - bottomReservePx).coerceAtLeast(topReservePx)
        isLandscape -> topReservePx
        else -> (rootHeightPx - estHeightPx - bottomReservePx).coerceAtLeast(topReservePx)
    }

    var dragX by remember(isLandscape, hasSavedPos, savedX) { mutableFloatStateOf(if (hasSavedPos) savedX else defaultX) }
    var dragY by remember(isLandscape, hasSavedPos, savedY) { mutableFloatStateOf(if (hasSavedPos) savedY else defaultY) }

    LaunchedEffect(rootWidthPx, rootHeightPx, boxW, boxH, hasSavedPos, savedX, savedY, defaultX, defaultY, avoidBottomGamepad, bottomReservePx, topReservePx) {
        if (rootWidthPx <= 0 || rootHeightPx <= 0 || isDragging || activeResizeEdge != null) return@LaunchedEffect
        val curW = if (boxW > 0) boxW.toFloat() else boxWidthPx
        val curH = if (boxH > 0) boxH.toFloat() else estHeightPx
        val maxX = (rootWidthPx - curW).coerceAtLeast(0f)
        val safeMaxY = if (avoidBottomGamepad) {
            (rootHeightPx - curH - bottomReservePx).coerceAtLeast(topReservePx.coerceAtMost((rootHeightPx - curH).coerceAtLeast(0f)))
        } else {
            (rootHeightPx - curH).coerceAtLeast(0f)
        }
        val minY = topReservePx.coerceAtMost(safeMaxY)
        if (!hasSavedPos) {
            dragX = defaultX.coerceIn(0f, maxX)
            dragY = defaultY.coerceIn(minY, safeMaxY)
        } else {
            dragX = savedX.coerceIn(0f, maxX)
            dragY = savedY.coerceIn(minY, safeMaxY)
        }
    }

    val fontFamily = remember(cfg.fontOption) { cfg.fontOption.toComposeFontFamily() }
    val fontWeight = remember(cfg.fontWeightLevel) { cfg.resolveFontWeight() }
    val textColor = remember(cfg.textColorArgb, cfg.textOpacity) {
        Color(cfg.textColorArgb.toInt()).copy(alpha = cfg.textOpacity.coerceIn(0.35f, 1.0f))
    }
    val bgColor = remember(cfg.bgColorArgb, cfg.bgOpacity) {
        Color(cfg.bgColorArgb.toInt()).copy(alpha = cfg.bgOpacity.coerceIn(0.0f, 0.90f))
    }
    val textShadow = remember {
        Shadow(color = Color.Black.copy(alpha = 0.65f), offset = Offset(0f, 1f), blurRadius = 3f)
    }
    val listState = rememberLazyListState()
    LaunchedEffect(permanentMsgs.size, permanentMsgs.lastOrNull()?.id, cfg.autoHideAfter3s) {
        if (!cfg.autoHideAfter3s && permanentMsgs.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(permanentMsgs.lastIndex) }
        }
    }

    val latestRootW by rememberUpdatedState(rootWidthPx)
    val latestRootH by rememberUpdatedState(rootHeightPx)
    val latestIsLandscape by rememberUpdatedState(isLandscape)
    val latestAvoidGamepad by rememberUpdatedState(avoidBottomGamepad)
    val latestTopReservePx by rememberUpdatedState(topReservePx)
    val latestBottomReservePx by rememberUpdatedState(bottomReservePx)
    val latestMinW by rememberUpdatedState(minWidthDp)
    val latestMaxW by rememberUpdatedState(maxWidthDp)
    val latestMinH by rememberUpdatedState(minHeightDp)
    val latestMaxH by rememberUpdatedState(maxHeightDp)
    val isInteracting = isDragging || activeResizeEdge != null

    val saveCurrentGeometry: () -> Unit = {
        LiveChatStylePrefs.update(context, latestIsLandscape) { cur ->
            cur.copy(
                boxWidthDp = liveWidthDp.coerceIn(latestMinW, latestMaxW),
                boxHeightDp = liveHeightDp.coerceIn(latestMinH, latestMaxH),
                offsetX = dragX,
                offsetY = dragY
            )
        }
    }

    val heightModifier = if (cfg.autoHideAfter3s) {
        Modifier.heightIn(min = 48.dp, max = liveHeightDp.dp)
    } else {
        Modifier.height(liveHeightDp.dp)
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = modifier
                    .align(Alignment.TopStart)
                    .absoluteOffset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
                    .width(liveWidthDp.dp)
                    .then(heightModifier)
                    .onSizeChanged { s ->
                        boxW = s.width
                        boxH = s.height
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgColor) // Borderless + soft light shading!
                    .then(
                        if (isInteracting) {
                            Modifier.border(1.dp, Color(0xFF60A5FA).copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        } else Modifier
                    )
                    .pointerInput(isLandscape) {
                        detectDragGestures(
                            onDragStart = {
                                isDragging = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragCancel = {
                                isDragging = false
                                saveCurrentGeometry()
                            },
                            onDragEnd = {
                                isDragging = false
                                saveCurrentGeometry()
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val maxX = (latestRootW - (if (boxW > 0) boxW else 1)).coerceAtLeast(0).toFloat()
                                val curH = (if (boxH > 0) boxH else 1).toFloat()
                                val safeMaxY = if (latestAvoidGamepad) {
                                    (latestRootH - curH - latestBottomReservePx).coerceAtLeast(latestTopReservePx.coerceAtMost((latestRootH - curH).coerceAtLeast(0f)))
                                } else {
                                    (latestRootH - curH).coerceAtLeast(0f)
                                }
                                val minY = if (latestAvoidGamepad) latestTopReservePx.coerceAtMost(safeMaxY) else 0f
                                dragX = (dragX + dragAmount.x).coerceIn(0f, maxX)
                                dragY = (dragY + dragAmount.y).coerceIn(minY, safeMaxY)
                            }
                        )
                    }
            ) {
                // Main RTL chat content (leaves slight clean clearance for resize edge strips)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (cfg.autoHideAfter3s) Modifier else Modifier.fillMaxHeight())
                            .padding(start = 10.dp, end = 10.dp, top = 5.dp, bottom = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        // Discreet minimal header row: drag indicator + double-tap compact/expand + settings gear
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(isLandscape) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            val compactH = if (latestIsLandscape) 116f else 138f
                                            val expandedH = if (latestIsLandscape) 215f else 300f
                                            val targetH = if (liveHeightDp > (compactH + expandedH) / 2f) compactH else expandedH
                                            val clampedH = targetH.coerceIn(latestMinH, latestMaxH)
                                            liveHeightDp = clampedH
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            LiveChatStylePrefs.update(context, latestIsLandscape) { cur ->
                                                cur.copy(boxHeightDp = clampedH)
                                            }
                                        }
                                    )
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.alpha(if (isInteracting) 0.96f else 0.52f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DragIndicator,
                                    contentDescription = "اسحب الدردشة",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp)
                                )
                                if (activeResizeEdge != null) {
                                    Text(
                                        text = "${liveWidthDp.roundToInt()}×${liveHeightDp.roundToInt()}",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF93C5FD),
                                        fontFamily = TajawalFontFamily
                                    )
                                } else if (isDragging) {
                                    Text(
                                        text = "تحريك حر",
                                        fontSize = 8.sp,
                                        color = Color.White,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(19.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = if (isInteracting) 0.50f else 0.24f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onOpenSettings
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "إعدادات الدردشة والخط",
                                    tint = Color.White.copy(alpha = 0.88f),
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                        }

                        @Composable
                        fun ChatLineRow(msg: YouTubeChatMessage) {
                            val senderRecord = roomUsers.firstOrNull { it.name.equals(msg.sender, ignoreCase = true) }
                            val senderAvatarModel = remember(senderRecord?.id, msg.sender, senderRecord?.avatarUrl) {
                                CloudflareClient.resolveAvatarModel(
                                    context,
                                    senderRecord?.avatarUrl.orEmpty(),
                                    senderRecord?.id ?: msg.sender,
                                    msg.sender
                                )
                            }
                            val hasSenderAvatar = senderAvatarModel.toString().isNotBlank()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (cfg.showAvatars) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .size(17.dp)
                                            .clip(CircleShape)
                                            .background(msg.avatarColor.copy(alpha = 0.85f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = msg.sender.take(1).ifBlank { "ع" },
                                            fontSize = 7.5.sp,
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
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.5.dp)) {
                                    Text(
                                        text = msg.sender.substringBefore(" ").take(14),
                                        fontSize = (cfg.fontSizeSp - 2.2f).coerceAtLeast(7.8f).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF93C5FD).copy(alpha = cfg.textOpacity.coerceIn(0.45f, 1.0f)),
                                        fontFamily = fontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(shadow = textShadow)
                                    )
                                    Text(
                                        text = msg.text,
                                        fontSize = cfg.fontSizeSp.sp,
                                        lineHeight = (cfg.fontSizeSp * 1.28f).sp,
                                        fontWeight = fontWeight,
                                        color = textColor,
                                        fontFamily = fontFamily,
                                        style = TextStyle(
                                            textDirection = TextDirection.ContentOrRtl,
                                            shadow = textShadow
                                        )
                                    )
                                }
                            }
                        }

                        if (cfg.autoHideAfter3s) {
                            visibleTimedItems.forEach { entry ->
                                key("drag_chat_timed_${entry.msg.id}") {
                                    val visState = remember { MutableTransitionState(false) }
                                    LaunchedEffect(entry.fadingOut) {
                                        visState.targetState = !entry.fadingOut
                                    }
                                    AnimatedVisibility(
                                        visibleState = visState,
                                        enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                                        exit = fadeOut(tween(300)) + shrinkVertically(tween(260))
                                    ) {
                                        ChatLineRow(entry.msg)
                                    }
                                }
                            }
                        } else if (permanentMsgs.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "اكتب أول رسالة • اسحب لتحريك أو تغيير الحجم",
                                    fontSize = 9.5.sp,
                                    color = Color.White.copy(alpha = 0.52f),
                                    fontFamily = TajawalFontFamily,
                                    style = TextStyle(shadow = textShadow)
                                )
                            }
                        } else {
                            // Permanent mode: swipe up/down freely with finger inside the exact resized box height!
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(permanentMsgs, key = { "drag_chat_perm_${it.id}" }) { msg ->
                                    ChatLineRow(msg)
                                }
                            }
                        }
                    }
                }

                // LEFT resize handle (anchored right edge!)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight(0.65f)
                        .width(12.dp)
                        .pointerInput(isLandscape) {
                            detectDragGestures(
                                onDragStart = {
                                    activeResizeEdge = "LEFT"
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onDragCancel = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDragEnd = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val dxDp = with(density) { dragAmount.x.toDp().value }
                                    val currentRightEdgePx = dragX + with(density) { liveWidthDp.dp.toPx() }
                                    val maxWByEdge = with(density) { currentRightEdgePx.toDp().value }.coerceIn(latestMinW, latestMaxW)
                                    val nextW = (liveWidthDp - dxDp).coerceIn(latestMinW, maxWByEdge)
                                    liveWidthDp = nextW
                                    dragX = (currentRightEdgePx - with(density) { nextW.dp.toPx() }).coerceAtLeast(0f)
                                }
                            )
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .width(2.5.dp)
                            .height(if (activeResizeEdge == "LEFT") 34.dp else 20.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (activeResizeEdge == "LEFT") Color(0xFF60A5FA)
                                else Color.White.copy(alpha = 0.24f)
                            )
                    )
                }

                // RIGHT resize handle (anchored left edge!)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight(0.65f)
                        .width(12.dp)
                        .pointerInput(isLandscape) {
                            detectDragGestures(
                                onDragStart = {
                                    activeResizeEdge = "RIGHT"
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onDragCancel = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDragEnd = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val dxDp = with(density) { dragAmount.x.toDp().value }
                                    val maxWByEdge = with(density) { (latestRootW - dragX).coerceAtLeast(0f).toDp().value }
                                        .coerceIn(latestMinW, latestMaxW)
                                    liveWidthDp = (liveWidthDp + dxDp).coerceIn(latestMinW, maxWByEdge)
                                }
                            )
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .width(2.5.dp)
                            .height(if (activeResizeEdge == "RIGHT") 34.dp else 20.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (activeResizeEdge == "RIGHT") Color(0xFF60A5FA)
                                else Color.White.copy(alpha = 0.24f)
                            )
                    )
                }

                // BOTTOM resize handle (adjusts height cleanly above gamepad/bottom bounds!)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(0.75f)
                        .height(14.dp)
                        .pointerInput(isLandscape) {
                            detectDragGestures(
                                onDragStart = {
                                    activeResizeEdge = "BOTTOM"
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onDragCancel = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDragEnd = {
                                    activeResizeEdge = null
                                    saveCurrentGeometry()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val dyDp = with(density) { dragAmount.y.toDp().value }
                                    val safeBottomLimitPx = if (latestAvoidGamepad) {
                                        (latestRootH - latestBottomReservePx).coerceAtLeast(dragY + with(density) { latestMinH.dp.toPx() })
                                    } else {
                                        latestRootH.toFloat()
                                    }
                                    val maxHByEdge = with(density) { (safeBottomLimitPx - dragY).coerceAtLeast(0f).toDp().value }
                                        .coerceIn(latestMinH, latestMaxH)
                                    liveHeightDp = (liveHeightDp + dyDp).coerceIn(latestMinH, maxHByEdge)
                                }
                            )
                        },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = 3.dp)
                            .width(if (activeResizeEdge == "BOTTOM") 52.dp else 32.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (activeResizeEdge == "BOTTOM") Color(0xFF60A5FA)
                                else Color.White.copy(alpha = 0.30f)
                            )
                    )
                }
            }
        }
    }
}

/**
 * Full Arabic Typography, Sizing & Behavior Studio Sheet for Live Chat (Independent per Portrait & Landscape!).
 */
@Composable
internal fun SharedLiveChatStyleSheet(
    isLandscape: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { LiveChatStylePrefs.ensureLoaded(context) }
    val cfg = LiveChatStylePrefs.configFor(isLandscape)

    val textColors = remember {
        listOf(
            0xFFFFFFFFL to "أبيض",
            0xFF93C5FDL to "أزرق",
            0xFFFDE047L to "ذهبي",
            0xFF6EE7B7L to "نعناعي",
            0xFFF9A8D4L to "وردي",
            0xFF67E8F9L to "سماوي",
            0xFFFDBA74L to "برتقالي",
            0xFF0F172AL to "داكن"
        )
    }
    val bgColors = remember {
        listOf(
            0xFF060B18L to "كحلي",
            0xFF000000L to "أسود",
            0xFF0F2942L to "أزرق",
            0xFF2E1065L to "بنفسجي",
            0xFF1F2937L to "رمادي",
            0xFFFFFFFFL to "ثلجي"
        )
    }
    val weightLabels = remember { listOf("رفيع", "عادي", "متوسط", "سميك", "عريض") }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = if (isLandscape) 20.dp else 0.dp, bottomEnd = if (isLandscape) 20.dp else 0.dp),
                color = Color(0xF50B1220),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                shadowElevation = 20.dp,
                modifier = Modifier
                    .fillMaxWidth(if (isLandscape) 0.72f else 1f)
                    .padding(bottom = if (isLandscape) 10.dp else 0.dp)
                    .heightIn(max = if (isLandscape) 315.dp else 560.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    // Header showing independent orientation scope
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.TextFormat, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(19.dp))
                            Text(
                                text = if (isLandscape) "إعدادات الدردشة • الوضع الأفقي" else "إعدادات الدردشة • الوضع العمودي",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = TajawalFontFamily
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(0.8f), modifier = Modifier.size(18.dp))
                        }
                    }

                    // Live Preview Box
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(cfg.bgColorArgb.toInt()).copy(alpha = cfg.bgOpacity.coerceIn(0f, 0.9f)))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "أحمد",
                                fontSize = (cfg.fontSizeSp - 2.2f).coerceAtLeast(8f).sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF93C5FD).copy(alpha = cfg.textOpacity),
                                fontFamily = cfg.fontOption.toComposeFontFamily()
                            )
                            Text(
                                text = "معاينة مباشرة لشكل الدردشة والخط العربي الأنيق ✨",
                                fontSize = cfg.fontSizeSp.sp,
                                fontWeight = cfg.resolveFontWeight(),
                                color = Color(cfg.textColorArgb.toInt()).copy(alpha = cfg.textOpacity),
                                fontFamily = cfg.fontOption.toComposeFontFamily()
                            )
                        }
                    }

                    // Display mode: 3s auto-hide OR permanent scrollable
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = { LiveChatStylePrefs.update(context, isLandscape) { it.copy(autoHideAfter3s = true) } },
                            shape = RoundedCornerShape(10.dp),
                            color = if (cfg.autoHideAfter3s) Color(0xFF2563EB) else Color.White.copy(0.08f),
                            border = BorderStroke(0.8.dp, if (cfg.autoHideAfter3s) Color(0xFF93C5FD) else Color.White.copy(0.14f)),
                            modifier = Modifier.weight(1f).height(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("إخفاء بعد 3 ثوانٍ", fontSize = 9.8.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            }
                        }
                        Surface(
                            onClick = { LiveChatStylePrefs.update(context, isLandscape) { it.copy(autoHideAfter3s = false) } },
                            shape = RoundedCornerShape(10.dp),
                            color = if (!cfg.autoHideAfter3s) Color(0xFF10B981) else Color.White.copy(0.08f),
                            border = BorderStroke(0.8.dp, if (!cfg.autoHideAfter3s) Color(0xFF6EE7B7) else Color.White.copy(0.14f)),
                            modifier = Modifier.weight(1f).height(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("بقاء دائم (تمرير)", fontSize = 9.8.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            }
                        }
                    }

                    // Arabic & modern font families
                    Text("نوع الخط", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.86f), fontFamily = TajawalFontFamily)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(LiveChatFontOption.entries) { opt ->
                            val sel = cfg.fontOption == opt
                            Surface(
                                onClick = { LiveChatStylePrefs.update(context, isLandscape) { it.copy(fontOption = opt) } },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) Color(0xFF2563EB) else Color.White.copy(0.08f),
                                border = BorderStroke(0.8.dp, if (sel) Color(0xFF93C5FD) else Color.White.copy(0.16f))
                            ) {
                                Text(
                                    text = opt.label,
                                    fontSize = 10.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    color = Color.White,
                                    fontFamily = opt.toComposeFontFamily(),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Font weight / thickness
                    Text("سمك الخط", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.86f), fontFamily = TajawalFontFamily)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        weightLabels.forEachIndexed { idx, lbl ->
                            val sel = cfg.fontWeightLevel == idx
                            Surface(
                                onClick = { LiveChatStylePrefs.update(context, isLandscape) { it.copy(fontWeightLevel = idx) } },
                                shape = RoundedCornerShape(9.dp),
                                color = if (sel) Color(0xFF7C3AED) else Color.White.copy(0.08f),
                                border = BorderStroke(0.8.dp, if (sel) Color(0xFFC4B5FD) else Color.White.copy(0.14f)),
                                modifier = Modifier.weight(1f).height(27.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(lbl, fontSize = 9.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = Color.White, fontFamily = TajawalFontFamily)
                                }
                            }
                        }
                    }

                    // Font size slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("حجم الخط", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            Text("${cfg.fontSizeSp.roundToInt()} sp", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                        }
                        Slider(
                            value = cfg.fontSizeSp,
                            onValueChange = { v -> LiveChatStylePrefs.update(context, isLandscape) { it.copy(fontSizeSp = v) } },
                            valueRange = 9f..20f,
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF60A5FA), activeTrackColor = Color(0xFF3B82F6), inactiveTrackColor = Color.White.copy(0.2f))
                        )
                    }

                    // Text color swatches + opacity
                    Text("لون الخط", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.86f), fontFamily = TajawalFontFamily)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(textColors) { (argb, _) ->
                            val sel = cfg.textColorArgb == argb
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb.toInt()))
                                    .border(if (sel) 2.2.dp else 1.dp, if (sel) Color(0xFF60A5FA) else Color.White.copy(0.35f), CircleShape)
                                    .clickable { LiveChatStylePrefs.update(context, isLandscape) { it.copy(textColorArgb = argb) } }
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("شفافية الخط", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            Text("${(cfg.textOpacity * 100).roundToInt()}%", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                        }
                        Slider(
                            value = cfg.textOpacity,
                            onValueChange = { v -> LiveChatStylePrefs.update(context, isLandscape) { it.copy(textOpacity = v) } },
                            valueRange = 0.35f..1.0f,
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF60A5FA), activeTrackColor = Color(0xFF3B82F6), inactiveTrackColor = Color.White.copy(0.2f))
                        )
                    }

                    // Background color swatches + opacity
                    Text("لون الخلفية (تظليل خفيف بدون حد)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.86f), fontFamily = TajawalFontFamily)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(bgColors) { (argb, _) ->
                            val sel = cfg.bgColorArgb == argb
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb.toInt()))
                                    .border(if (sel) 2.2.dp else 1.dp, if (sel) Color(0xFF60A5FA) else Color.White.copy(0.35f), CircleShape)
                                    .clickable { LiveChatStylePrefs.update(context, isLandscape) { it.copy(bgColorArgb = argb) } }
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("شفافية الخلفية", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            Text("${(cfg.bgOpacity * 100).roundToInt()}%", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                        }
                        Slider(
                            value = cfg.bgOpacity,
                            onValueChange = { v -> LiveChatStylePrefs.update(context, isLandscape) { it.copy(bgOpacity = v) } },
                            valueRange = 0.0f..0.90f,
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF34D399), activeTrackColor = Color(0xFF10B981), inactiveTrackColor = Color.White.copy(0.2f))
                        )
                    }

                    // Box width & height sliders (also resizable via direct drag on bottom & sides!)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("عرض مربع الدردشة", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            Text("${cfg.boxWidthDp.roundToInt()} dp", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                        }
                        Slider(
                            value = cfg.boxWidthDp.coerceIn(150f, 440f),
                            onValueChange = { v -> LiveChatStylePrefs.update(context, isLandscape) { it.copy(boxWidthDp = v) } },
                            valueRange = 150f..440f,
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF60A5FA), activeTrackColor = Color(0xFF3B82F6), inactiveTrackColor = Color.White.copy(0.2f))
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("ارتفاع مربع الدردشة", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            Text("${cfg.boxHeightDp.roundToInt()} dp", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF34D399), fontFamily = TajawalFontFamily)
                        }
                        Slider(
                            value = cfg.boxHeightDp.coerceIn(88f, 420f),
                            onValueChange = { v -> LiveChatStylePrefs.update(context, isLandscape) { it.copy(boxHeightDp = v) } },
                            valueRange = 88f..420f,
                            modifier = Modifier.fillMaxWidth().height(22.dp),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF34D399), activeTrackColor = Color(0xFF10B981), inactiveTrackColor = Color.White.copy(0.2f))
                        )
                    }

                    // Toggle avatars + Copy from other orientation
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = { LiveChatStylePrefs.update(context, isLandscape) { it.copy(showAvatars = !it.showAvatars) } },
                            shape = RoundedCornerShape(9.dp),
                            color = if (cfg.showAvatars) Color(0xFF2563EB).copy(0.75f) else Color.White.copy(0.08f),
                            modifier = Modifier.weight(1f).height(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(if (cfg.showAvatars) "الصور: ظاهرة" else "الصور: مخفية", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            }
                        }
                        Surface(
                            onClick = { LiveChatStylePrefs.copyFromOtherOrientation(context, targetIsLandscape = isLandscape) },
                            shape = RoundedCornerShape(9.dp),
                            color = Color(0xFF7C3AED).copy(0.45f),
                            modifier = Modifier.weight(1.25f).height(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (isLandscape) "نسخ تنسيق العمودي" else "نسخ تنسيق الأفقي",
                                    fontSize = 8.8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                        }
                    }

                    // Reset Size & Position + Reset Defaults (for THIS orientation only!)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = { LiveChatStylePrefs.resetSizeAndPosition(context, isLandscape) },
                            shape = RoundedCornerShape(9.dp),
                            color = Color.White.copy(0.11f),
                            modifier = Modifier.weight(1.3f).height(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("إعادة الحجم والموقع", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            }
                        }
                        Surface(
                            onClick = { LiveChatStylePrefs.resetDefaults(context, isLandscape) },
                            shape = RoundedCornerShape(9.dp),
                            color = Color(0xFFDC2626).copy(0.35f),
                            modifier = Modifier.weight(0.9f).height(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("افتراضي", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFECACA), fontFamily = TajawalFontFamily)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Portrait Default Camera Tray:
 * - Anchored by default INSIDE the video stage near the bottom edge.
 * - Fits up to 4 cameras cleanly side-by-side; when >4 cameras join (5..8+), tiles shrink smoothly so all stay tidy!
 * - Entire tray is freely draggable anywhere on screen.
 */
@Composable
private fun SharedPortraitDraggableCameraTray(
    activeCameraUsers: List<YouTubeRoomUser>,
    rootWidthPx: Int,
    rootHeightPx: Int,
    defaultBottomOffsetDp: Dp,
    tileContent: @Composable (user: YouTubeRoomUser, compact: Boolean, tileWidth: Dp, tileHeight: Dp) -> Unit
) {
    if (activeCameraUsers.isEmpty()) return
    val density = LocalDensity.current
    val count = activeCameraUsers.size
    val cols = when {
        count <= 4 -> count
        count <= 6 -> 3
        else -> 4
    }
    val screenWdp = if (rootWidthPx > 0) with(density) { rootWidthPx.toDp() } else 360.dp
    val usableWdp = (screenWdp - 24.dp).coerceAtLeast(220.dp)
    val gap = 4.dp
    val tileW: Dp = when {
        count <= 2 -> ((usableWdp - gap * 3) / 4f).coerceIn(68.dp, 86.dp)
        count == 3 -> ((usableWdp - gap * 3) / 3.5f).coerceIn(66.dp, 84.dp)
        count == 4 -> ((usableWdp - gap * 3) / 4f).coerceIn(58.dp, 80.dp)
        count <= 6 -> ((usableWdp - gap * 4) / 4.8f).coerceIn(48.dp, 64.dp)
        else -> ((usableWdp - gap * 5) / 5.4f).coerceIn(42.dp, 58.dp)
    }
    val tileH: Dp = (tileW * 1.24f).coerceIn(54.dp, 102.dp)

    var trayW by remember { mutableIntStateOf(0) }
    var trayH by remember { mutableIntStateOf(0) }
    var hasUserDragged by remember { mutableStateOf(false) }
    var offX by remember { mutableFloatStateOf(0f) }
    var offY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    LaunchedEffect(rootWidthPx, rootHeightPx, trayW, trayH, defaultBottomOffsetDp, hasUserDragged) {
        if (rootWidthPx <= 0 || rootHeightPx <= 0 || trayW <= 0 || trayH <= 0 || isDragging) return@LaunchedEffect
        val maxX = (rootWidthPx - trayW).coerceAtLeast(0).toFloat()
        val maxY = (rootHeightPx - trayH).coerceAtLeast(0).toFloat()
        if (!hasUserDragged) {
            offX = ((rootWidthPx - trayW) / 2f).coerceIn(0f, maxX)
            val bottomPx = with(density) { defaultBottomOffsetDp.toPx() }
            offY = (rootHeightPx - trayH - bottomPx).coerceIn(0f, maxY)
        } else {
            offX = offX.coerceIn(0f, maxX)
            offY = offY.coerceIn(0f, maxY)
        }
    }

    val latestRootW by rememberUpdatedState(rootWidthPx)
    val latestRootH by rememberUpdatedState(rootHeightPx)
    val rows = remember(activeCameraUsers, cols) { activeCameraUsers.chunked(cols) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .absoluteOffset { IntOffset(offX.roundToInt(), offY.roundToInt()) }
                    .onSizeChanged { s ->
                        trayW = s.width
                        trayH = s.height
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                hasUserDragged = true
                                isDragging = true
                            },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false },
                            onDrag = { change, drag ->
                                change.consume()
                                val maxX = (latestRootW - trayW).coerceAtLeast(0).toFloat()
                                val maxY = (latestRootH - trayH).coerceAtLeast(0).toFloat()
                                offX = (offX + drag.x).coerceIn(0f, maxX)
                                offY = (offY + drag.y).coerceIn(0f, maxY)
                            }
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                // Subtle floating drag bar hint (visible only while dragging or gently translucent)
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = if (isDragging) 0.90f else 0.36f))
                )
                rows.forEach { rowUsers ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rowUsers.forEach { u ->
                            tileContent(u, count > 4, tileW, tileH)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Physical LEFT-side smart social overlay for fullscreen landscape across ALL rooms:
 * - Voice: appears ONLY while a member is actively speaking (with 1.2s grace hold), fades away when silent.
 * - Live chat messages are now rendered in SharedDraggableLiveChatBox for full drag & Arabic font customization!
 */
@Composable
internal fun SharedLeftSideSmartSocialHud(
    roomUsers: List<YouTubeRoomUser>,
    chatMessages: List<YouTubeChatMessage>,
    currentUserId: String,
    isLocalTalking: Boolean,
    isLocalCameraActive: Boolean,
    showVoice: Boolean,
    showCameras: Boolean,
    showChat: Boolean,
    voiceAlpha: Float = 0.88f,
    onToggleOwnMic: (() -> Unit)? = null,
    onSwitchOwnCamera: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision

    // Track speakers with a short 1.2s grace period so voice pills don't flicker between syllables
    val speakerHoldUntilMs = remember { mutableStateMapOf<String, Long>() }
    var speakerTick by remember { mutableIntStateOf(0) }

    val activeSpeakerIdsNow = remember(roomUsers.toList(), isLocalTalking, currentUserId) {
        roomUsers.mapNotNull { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            val speaking = if (isMe) (isLocalTalking && !u.isMutedVoice) else (u.isSpeaking && !u.isMutedVoice)
            if (speaking) u.id else null
        }.toSet()
    }

    LaunchedEffect(activeSpeakerIdsNow) {
        val now = System.currentTimeMillis()
        for (id in activeSpeakerIdsNow) {
            speakerHoldUntilMs[id] = now + 650L
        }
        speakerTick++
    }

    // Track recent incoming non-system chat messages (auto-fade after 6s)
    val recentHudChats = remember { mutableStateListOf<SharedHudChatItem>() }
    val seenMessageIds = remember { mutableSetOf<String>() }
    var hasSeededInitialChats by remember { mutableStateOf(false) }
    val latestMsgId = chatMessages.lastOrNull()?.id

    LaunchedEffect(chatMessages.size, latestMsgId) {
        val now = System.currentTimeMillis()
        if (!hasSeededInitialChats) {
            hasSeededInitialChats = true
            // Seed existing history except if the room only has a freshly sent user message
            if (chatMessages.size > 1 || chatMessages.firstOrNull()?.sender == "النظام") {
                chatMessages.forEach { seenMessageIds.add(it.id) }
                return@LaunchedEffect
            }
        }
        var addedAny = false
        for (m in chatMessages.takeLast(6)) {
            if (seenMessageIds.add(m.id)) {
                if (!m.id.startsWith("sys_") && m.sender != "النظام" && m.text.isNotBlank()) {
                    recentHudChats.add(SharedHudChatItem(msg = m, expiresAtMs = now + 7_500L))
                    addedAny = true
                }
            }
        }
        if (addedAny) {
            while (recentHudChats.size > 4) {
                recentHudChats.removeAt(0)
            }
        }
    }

    // Single lightweight cleanup loop for BOTH speaking grace expiry and chat fade-out
    LaunchedEffect(Unit) {
        while (true) {
            delay(350L)
            val now = System.currentTimeMillis()
            if (speakerHoldUntilMs.isNotEmpty()) {
                val expired = speakerHoldUntilMs.entries.filter { (id, until) ->
                    id !in activeSpeakerIdsNow && until <= now
                }.map { it.key }
                if (expired.isNotEmpty()) {
                    expired.forEach { speakerHoldUntilMs.remove(it) }
                    speakerTick++
                }
            }
            if (recentHudChats.isNotEmpty()) {
                for (i in recentHudChats.indices) {
                    val item = recentHudChats[i]
                    if (!item.fadingOut && item.expiresAtMs - now <= 420L) {
                        recentHudChats[i] = item.copy(fadingOut = true)
                    }
                }
                recentHudChats.removeAll { it.expiresAtMs <= now }
            }
        }
    }

    val speakingBlue = Color(0xFF3B82F6)
    val speakingBlueBg = Color(0xD61E3A8A)

    val activeCameraUsers = remember(roomUsers.toList(), isLocalCameraActive, currentUserId, zegoStreamRev, showCameras) {
        if (!showCameras) emptyList()
        else roomUsers.filter { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            if (isMe) isLocalCameraActive
            else (u.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(u.id))
        }.take(8)
    }

    // If a member's camera is ON and displayed, do NOT show a separate floating voice pill for them
    val activeCameraUserIds = remember(activeCameraUsers) {
        activeCameraUsers.map { it.id.lowercase() }.toSet()
    }

    val visibleSpeakers = remember(roomUsers.toList(), activeSpeakerIdsNow, speakerTick, showVoice, activeCameraUserIds) {
        if (!showVoice) emptyList()
        else {
            val now = System.currentTimeMillis()
            roomUsers.filter { u ->
                u.id.lowercase() !in activeCameraUserIds &&
                    (u.id in activeSpeakerIdsNow || (speakerHoldUntilMs[u.id] ?: 0L) > now)
            }.take(4)
        }
    }

    if (visibleSpeakers.isEmpty()) {
        return
    }

    Column(
        modifier = modifier.widthIn(max = 196.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 1. Active Speakers ONLY (disappear smoothly when silent)
        if (showVoice && visibleSpeakers.isNotEmpty()) {
            visibleSpeakers.forEach { user ->
                val isSpeakingNow = user.id in activeSpeakerIdsNow
                val avatarModel = remember(user.id, user.name, user.avatarUrl) {
                    CloudflareClient.resolveAvatarModel(context, user.avatarUrl, user.id, user.name)
                }
                val hasAvatar = avatarModel.toString().isNotBlank()

                key("spk_${user.id}") {
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.9f),
                        exit = fadeOut(tween(260))
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (isSpeakingNow) speakingBlueBg else Color(0xAA0F172A),
                                border = BorderStroke(
                                    1.2.dp,
                                    if (isSpeakingNow) speakingBlue else Color(0xFF60A5FA).copy(alpha = 0.55f)
                                ),
                                modifier = Modifier.alpha(voiceAlpha.coerceIn(0.25f, 1.0f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(user.avatarBg.copy(alpha = 0.85f))
                                            .border(1.2.dp, speakingBlue, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = user.name.take(1).ifBlank { "ع" },
                                            fontSize = 8.5.sp,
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
                                        text = user.name.substringBefore(" ").take(12),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 88.dp)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        tint = if (isSpeakingNow) Color(0xFF93C5FD) else Color(0x9993C5FD),
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cameras are rendered in SharedDraggableCamerasGridBox and Live Chat in SharedDraggableLiveChatBox
    }
}

/**
 * Unified freely-draggable multi-camera grid box for fullscreen landscape:
 * - Houses ALL active cameras (1, 2, 4, 6+) side-by-side inside ONE single movable container box.
 * - Uses natural phone-camera proportions (no crop/zoom, paired with Agora RENDER_MODE_FIT).
 * - Double-tapping your own camera flips front <-> back.
 * - Shows full display name (up to 2 lines) + soft mic/mute button neatly below each feed.
 * - Supports live user-adjustable transparency (`cameraAlpha`).
 */
internal fun detectRoomHostUser(roomUsers: List<YouTubeRoomUser>, fallbackName: String = ""): YouTubeRoomUser? {
    if (roomUsers.isEmpty()) return null
    val byRole = roomUsers.firstOrNull { u ->
        val r = u.role.lowercase()
        r.contains("مضيف") || r.contains("مالك") || r.contains("صاحب") || r.contains("host") || r.contains("owner")
    }
    if (byRole != null) return byRole
    if (fallbackName.isNotBlank()) {
        val byName = roomUsers.firstOrNull { it.name.equals(fallbackName, ignoreCase = true) }
        if (byName != null) return byName
    }
    return roomUsers.firstOrNull()
}

/**
 * Flush zero-gap camera feed tile used across BOTH Landscape Fullscreen AND Portrait Live-Broadcast modes:
 * - Zero empty frame/gap around the camera: Agora RENDER_MODE_HIDDEN fills 100% of clipped bounds
 * - Thin crisp border sits directly on the actual camera video boundary
 * - Soft translucent bottom scrim overlay holds full display name + mic/mute toggle cleanly inside the video edge
 */
@Composable
internal fun FlushLiveCameraTile(
    camUser: YouTubeRoomUser,
    isMe: Boolean,
    isMicActive: Boolean,
    isSpeakingNow: Boolean,
    isSpotlight: Boolean,
    isPinnedHero: Boolean = false,
    showCollapseChip: Boolean = false,
    compactMode: Boolean = false,
    onCollapseClick: (() -> Unit)? = null,
    onToggleMic: (() -> Unit)? = null,
    onSwitchOwnCamera: (() -> Unit)? = null,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision
    val borderColor = when {
        isSpotlight || isPinnedHero -> Color(0xFF60A5FA)
        isSpeakingNow -> Color(0xFF3B82F6)
        isMe && isMicActive -> Color(0xFF10B981).copy(alpha = 0.88f)
        else -> Color.White.copy(alpha = 0.24f)
    }
    val borderWidth = if (isSpotlight || isSpeakingNow || isPinnedHero) 1.5.dp else 0.75.dp
    val micBtnSize = when {
        isSpotlight -> 21.dp
        compactMode -> 13.dp
        else -> 16.dp
    }
    val micIconSize = when {
        isSpotlight -> 12.dp
        compactMode -> 7.5.dp
        else -> 9.5.dp
    }
    val nameFontSize = when {
        isSpotlight -> 9.5.sp
        compactMode -> 6.0.sp
        else -> 7.6.sp
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color.Black)
            .border(borderWidth, borderColor, RoundedCornerShape(cornerRadius))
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

        // Subtle top-start collapse or pinned hero badge
        if (showCollapseChip && onCollapseClick != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0x99000000))
                    .clickable(onClick = onCollapseClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.FullscreenExit,
                    contentDescription = "تصغير الكاميرا",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        } else if (isPinnedHero) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(3.dp)
                    .size(if (compactMode) 14.dp else 18.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC2563EB)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = "الكاميرا الرئيسية",
                    tint = Color.White,
                    modifier = Modifier.size(if (compactMode) 8.5.dp else 11.dp)
                )
            }
        }

        // Camera-switch icon intentionally removed per user request (double-tap own camera to flip front/back)

        // Seamless bottom gradient scrim INSIDE the camera bounds (zero gap below frame!)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                if (isSpeakingNow) Color(0xD81E3A8A) else Color(0xCC000000)
                            )
                        )
                    )
                    .padding(
                        horizontal = if (isSpotlight) 5.dp else if (compactMode) 2.dp else 3.5.dp,
                        vertical = if (isSpotlight) 3.5.dp else if (compactMode) 1.5.dp else 2.5.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isSpotlight) 4.dp else 2.dp)
            ) {
                Text(
                    text = camUser.name.ifBlank { "عضو" },
                    fontSize = nameFontSize,
                    lineHeight = (nameFontSize.value + 1.2f).sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSpeakingNow) Color(0xFFBFDBFE) else Color.White,
                    fontFamily = TajawalFontFamily,
                    maxLines = if (isSpotlight) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onToggleMic != null) {
                    Surface(
                        onClick = onToggleMic,
                        shape = CircleShape,
                        color = when {
                            isSpeakingNow -> Color(0xFF3B82F6)
                            isMicActive -> Color(0xFF10B981).copy(alpha = 0.90f)
                            else -> Color(0xFFDC2626).copy(alpha = 0.85f)
                        },
                        modifier = Modifier.size(micBtnSize)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isMicActive) Icons.Default.Mic else Icons.Default.MicOff,
                                contentDescription = if (isMe) "تشغيل/إيقاف الصوت" else "كتم صوت العضو",
                                tint = Color.White,
                                modifier = Modifier.size(micIconSize)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SharedDraggableCamerasGridBox(
    roomUsers: List<YouTubeRoomUser>,
    currentUserId: String,
    isLocalTalking: Boolean,
    isLocalCameraActive: Boolean,
    cameraAlpha: Float,
    cameraSizeMode: Int,
    cameraLayoutMode: Int = FullscreenHudPrefs.CAM_LAYOUT_GRID,
    rootWidthPx: Int,
    rootHeightPx: Int,
    offsetX: Float,
    offsetY: Float,
    onOffsetChange: (Float, Float) -> Unit,
    onBoxSizeChanged: ((Int, Int) -> Unit)? = null,
    onUserDragStarted: (() -> Unit)? = null,
    onToggleOwnMic: (() -> Unit)? = null,
    onSwitchOwnCamera: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision
    val locallyMutedPeers = remember { mutableStateMapOf<String, Boolean>() }
    var expandedUserId by remember { mutableStateOf<String?>(null) }

    val activeCameraUsers = remember(roomUsers.toList(), isLocalCameraActive, currentUserId, zegoStreamRev) {
        roomUsers.filter { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            if (isMe) isLocalCameraActive
            else (u.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(u.id))
        }.take(8)
    }

    LaunchedEffect(activeCameraUsers) {
        val id = expandedUserId
        if (id != null && activeCameraUsers.none { it.id == id }) {
            expandedUserId = null
        }
    }

    if (activeCameraUsers.isEmpty()) return

    var boxWidthPx by remember { mutableIntStateOf(0) }
    var boxHeightPx by remember { mutableIntStateOf(0) }

    // Always read live latest bounds & offset inside non-restarting gesture coroutines!
    val latestOffsetX by rememberUpdatedState(offsetX)
    val latestOffsetY by rememberUpdatedState(offsetY)
    val latestRootW by rememberUpdatedState(rootWidthPx)
    val latestRootH by rememberUpdatedState(rootHeightPx)
    val latestBoxW by rememberUpdatedState(boxWidthPx)
    val latestBoxH by rememberUpdatedState(boxHeightPx)
    val latestOnOffsetChange by rememberUpdatedState(onOffsetChange)
    val latestOnUserDragStarted by rememberUpdatedState(onUserDragStarted)
    val latestOnSwitchOwnCamera by rememberUpdatedState(onSwitchOwnCamera)

    val applyDragDelta: (Float, Float) -> Unit = { dx, dy ->
        val maxX = (latestRootW - latestBoxW).coerceAtLeast(0).toFloat()
        val maxY = (latestRootH - latestBoxH).coerceAtLeast(0).toFloat()
        val nx = (latestOffsetX + dx).coerceIn(0f, maxX)
        val ny = (latestOffsetY + dy).coerceIn(0f, maxY)
        latestOnUserDragStarted?.invoke()
        latestOnOffsetChange(nx, ny)
    }

    // Scale multiplier preserving the 3 selectable camera size presets: Small / Medium / Large
    val sizeScale = when (cameraSizeMode) {
        FullscreenHudPrefs.CAMERA_SIZE_SMALL -> 0.80f
        FullscreenHudPrefs.CAMERA_SIZE_LARGE -> 1.24f
        else -> 1.0f
    }

    // Natural 3:4 portrait aspect ratio matching Agora's 480x640 camera stream (zero awkward zoom, zero border gap!)
    val baseSmallW = (52.dp * sizeScale).coerceIn(36.dp, 86.dp)
    val baseSmallH = (baseSmallW * 1.32f).coerceIn(46.dp, 114.dp)
    val heroW = (104.dp * sizeScale).coerceIn(76.dp, 168.dp)
    val heroH = (heroW * 1.28f).coerceIn(96.dp, 214.dp)
    val dualW = (80.dp * sizeScale).coerceIn(58.dp, 128.dp)
    val dualH = (dualW * 1.28f).coerceIn(74.dp, 164.dp)

    val count = activeCameraUsers.size
    val hostUser = remember(activeCameraUsers, roomUsers.toList()) {
        detectRoomHostUser(activeCameraUsers) ?: activeCameraUsers.firstOrNull()
    }
    val speakingActiveUser = activeCameraUsers.firstOrNull { u ->
        val isMe = u.id.equals(currentUserId, ignoreCase = true)
        val isMuted = !isMe && (locallyMutedPeers[u.id] == true)
        if (isMe) (isLocalTalking && !u.isMutedVoice) else (u.isSpeaking && !u.isMutedVoice && !isMuted)
    }
    val manualExpandedUser = expandedUserId?.let { eid -> activeCameraUsers.firstOrNull { it.id == eid } }

    @Composable
    fun DraggableTile(
        camUser: YouTubeRoomUser,
        w: Dp,
        h: Dp,
        isSpotlight: Boolean,
        compact: Boolean = false,
        cornerRadius: Dp = if (isSpotlight) 11.dp else 8.dp
    ) {
        val isMe = camUser.id.equals(currentUserId, ignoreCase = true)
        val isLocallyMutedPeer = !isMe && (locallyMutedPeers[camUser.id] == true)
        val isMicActive = if (isMe) isLocalTalking else (!camUser.isMutedVoice && !isLocallyMutedPeer)
        val isSpeakingNow = if (isMe) (isLocalTalking && !camUser.isMutedVoice) else (camUser.isSpeaking && !camUser.isMutedVoice && !isLocallyMutedPeer)

        key("cam_grid_${camUser.id}_${if (isSpotlight) "sp" else "gr"}_${cameraLayoutMode}") {
            FlushLiveCameraTile(
                camUser = camUser,
                isMe = isMe,
                isMicActive = isMicActive,
                isSpeakingNow = isSpeakingNow,
                isSpotlight = isSpotlight,
                showCollapseChip = manualExpandedUser?.id == camUser.id,
                compactMode = compact,
                onCollapseClick = { expandedUserId = null },
                onToggleMic = {
                    if (isMe) {
                        onToggleOwnMic?.invoke()
                    } else {
                        val nextMuted = !isLocallyMutedPeer
                        locallyMutedPeers[camUser.id] = nextMuted
                        ZegoCallManager.setRemoteUserAudioMuted(camUser.id, nextMuted)
                    }
                },
                onSwitchOwnCamera = if (isMe) latestOnSwitchOwnCamera else null,
                cornerRadius = cornerRadius,
                modifier = Modifier
                    .size(width = w, height = h)
                    .pointerInput(camUser.id, isMe) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            var isDragging = false
                            var totalMove = 0f
                            var released = false
                            while (!released) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    released = true
                                    break
                                }
                                val delta = change.positionChange()
                                totalMove += hypot(delta.x, delta.y)
                                if (!isDragging && totalMove > touchSlop) {
                                    isDragging = true
                                }
                                if (isDragging && (abs(delta.x) > 0f || abs(delta.y) > 0f)) {
                                    change.consume()
                                    applyDragDelta(delta.x, delta.y)
                                }
                            }
                            if (!isDragging) {
                                if (isMe && latestOnSwitchOwnCamera != null) {
                                    val secondDown = withTimeoutOrNull(220L) {
                                        awaitFirstDown(requireUnconsumed = true)
                                    }
                                    if (secondDown != null) {
                                        while (true) {
                                            val ev2 = awaitPointerEvent()
                                            val ch2 = ev2.changes.firstOrNull { it.id == secondDown.id } ?: break
                                            if (!ch2.pressed) break
                                        }
                                        latestOnSwitchOwnCamera?.invoke()
                                    } else {
                                        expandedUserId = if (expandedUserId == camUser.id) null else camUser.id
                                    }
                                } else {
                                    expandedUserId = if (expandedUserId == camUser.id) null else camUser.id
                                }
                            }
                        }
                    }
            )
        }
    }

    // Completely invisible outer draggable frame (zero outer bg/border/shadow/gap!)
    Box(
        modifier = modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .wrapContentSize()
            .onSizeChanged { s ->
                boxWidthPx = s.width
                boxHeightPx = s.height
                onBoxSizeChanged?.invoke(s.width, s.height)
                if (rootWidthPx > 0 && rootHeightPx > 0) {
                    val clampedX = offsetX.coerceIn(0f, (rootWidthPx - s.width).coerceAtLeast(0).toFloat())
                    val clampedY = offsetY.coerceIn(0f, (rootHeightPx - s.height).coerceAtLeast(0).toFloat())
                    if (clampedX != offsetX || clampedY != offsetY) {
                        onOffsetChange(clampedX, clampedY)
                    }
                }
            }
            .alpha(cameraAlpha.coerceIn(0.25f, 1.0f))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    applyDragDelta(dragAmount.x, dragAmount.y)
                }
            }
    ) {
        // Manual tap spotlight takes priority over layout preset cleanly
        when {
            manualExpandedUser != null -> {
                val others = activeCameraUsers.filter { it.id != manualExpandedUser.id }
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    DraggableTile(manualExpandedUser, heroW * 1.15f, heroH * 1.12f, isSpotlight = true)
                    if (others.isNotEmpty()) {
                        others.chunked(if (others.size <= 3) 3 else 4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                row.forEach { u ->
                                    DraggableTile(u, (baseSmallW * 0.86f).coerceAtLeast(32.dp), (baseSmallH * 0.86f).coerceAtLeast(42.dp), isSpotlight = false, compact = true, cornerRadius = 7.dp)
                                }
                            }
                        }
                    }
                }
            }

            cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_HOST_BIG ||
                cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_SPEAKER_BIG -> {
                val hero = if (cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_SPEAKER_BIG) {
                    speakingActiveUser ?: hostUser ?: activeCameraUsers.first()
                } else {
                    hostUser ?: activeCameraUsers.first()
                }
                val others = activeCameraUsers.filter { it.id != hero.id }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (others.isNotEmpty()) {
                        val cols = if (others.size <= 3) 1 else 2
                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            others.chunked(cols).forEach { rUsers ->
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    rUsers.forEach { u ->
                                        val mw = if (others.size >= 5) baseSmallW * 0.78f else baseSmallW * 0.88f
                                        DraggableTile(u, mw, mw * 1.28f, isSpotlight = false, compact = true, cornerRadius = 7.dp)
                                    }
                                }
                            }
                        }
                    }
                    DraggableTile(hero, heroW, heroH, isSpotlight = true)
                }
            }

            cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_DUAL_BIG -> {
                val topTwo = activeCameraUsers.take(2)
                val rest = activeCameraUsers.drop(2)
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    if (rest.isNotEmpty()) {
                        rest.chunked(if (rest.size <= 4) rest.size else 3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                row.forEach { u ->
                                    DraggableTile(u, baseSmallW * 0.85f, baseSmallH * 0.85f, isSpotlight = false, compact = true, cornerRadius = 7.dp)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        topTwo.forEach { u ->
                            DraggableTile(u, dualW, dualH, isSpotlight = true)
                        }
                    }
                }
            }

            cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_VERTICAL_STRIP -> {
                val w = if (count >= 5) (baseSmallW * 0.82f) else baseSmallW
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    activeCameraUsers.take(6).forEach { u ->
                        DraggableTile(u, w, w * 1.22f, isSpotlight = false, compact = count >= 5, cornerRadius = 8.dp)
                    }
                }
            }

            cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_HORIZONTAL_STRIP -> {
                val w = when {
                    count >= 7 -> baseSmallW * 0.72f
                    count >= 5 -> baseSmallW * 0.84f
                    else -> baseSmallW
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    activeCameraUsers.forEach { u ->
                        DraggableTile(u, w, w * 1.28f, isSpotlight = false, compact = count >= 5, cornerRadius = 8.dp)
                    }
                }
            }

            cameraLayoutMode == FullscreenHudPrefs.CAM_LAYOUT_PIP_STACK -> {
                val hero = speakingActiveUser ?: hostUser ?: activeCameraUsers.first()
                val others = activeCameraUsers.filter { it.id != hero.id }
                val pipCorner = others.firstOrNull()
                val extraStrip = others.drop(1)
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    if (extraStrip.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            extraStrip.take(6).forEach { u ->
                                DraggableTile(u, baseSmallW * 0.74f, baseSmallH * 0.74f, isSpotlight = false, compact = true, cornerRadius = 7.dp)
                            }
                        }
                    }
                    Box(modifier = Modifier.wrapContentSize()) {
                        DraggableTile(hero, heroW * 1.08f, heroH * 1.08f, isSpotlight = true, cornerRadius = 11.dp)
                        if (pipCorner != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(4.dp)
                            ) {
                                DraggableTile(pipCorner, baseSmallW * 0.78f, baseSmallH * 0.78f, isSpotlight = false, compact = true, cornerRadius = 7.dp)
                            }
                        }
                    }
                }
            }

            else -> { // CAM_LAYOUT_GRID (default balanced grid of 1..8 natural portrait feeds)
                val cols = when {
                    count <= 1 -> 1
                    count <= 4 -> 2
                    count <= 6 -> 3
                    else -> 4
                }
                val cellW = when {
                    count == 1 -> (72.dp * sizeScale).coerceIn(52.dp, 118.dp)
                    count == 2 -> (64.dp * sizeScale).coerceIn(46.dp, 102.dp)
                    count <= 4 -> (58.dp * sizeScale).coerceIn(40.dp, 92.dp)
                    count <= 6 -> (46.dp * sizeScale).coerceIn(34.dp, 74.dp)
                    else -> (38.dp * sizeScale).coerceIn(28.dp, 60.dp)
                }
                val cellH = (cellW * 1.32f)
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    activeCameraUsers.chunked(cols).forEach { rowUsers ->
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            rowUsers.forEach { u ->
                                DraggableTile(u, cellW, cellH, isSpotlight = false, compact = count >= 5, cornerRadius = if (count >= 7) 6.dp else 8.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FullscreenIconChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean = false,
    activeColor: Color = Color(0xFF2563EB),
    size: Dp = 32.dp,
    iconSize: Dp = 17.dp,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (active) activeColor.copy(alpha = 0.86f) else Color(0xFF0F172A).copy(alpha = 0.68f),
        border = BorderStroke(1.dp, if (active) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.22f)),
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

private fun formatFullscreenTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
    else String.format("%02d:%02d", m, s)
}

/**
 * Unified Edge-to-Edge Rotated Fullscreen Shell used across ALL rooms (Games, M3U, Movies, TV, YouTube):
 * - Zero cutouts / zero system bars / zero margins (fills 100% of the rotated screen)
 * - Tiny floating icon-only button at top to reveal/hide the top settings bar
 * - Top settings bar auto-hides after 5 seconds of inactivity (pauses while adjusting volume/seek/settings)
 * - Tapping empty screen hides/shows the floating trigger & bar cleanly
 * - Volume slider + Smart Voice Isolation popover (AI AEC + Smart Duck / Strict Mute / Off)
 * - Precise top-bar Seek bar (-10s / Slider / +10s) for VOD & YouTube rooms
 * - Quick Mic (Talk) & Camera toggles right inside the top bar & settings popover
 * - Freely draggable floating message composer box (toggled from top bar, clamped inside screen)
 * - Physical LEFT-side smart social HUD (active speakers ONLY, active cameras ONLY, soft chat)
 * - Optional persistent overlay (used ONLY in Games Room for gamepad/joystick!)
 */
@Composable
internal fun SharedFullscreenLandscapeShell(
    roomUsers: List<YouTubeRoomUser>,
    chatMessages: List<YouTubeChatMessage>,
    currentUserId: String,
    isLocalTalking: Boolean,
    isLocalCameraActive: Boolean,
    isFillScreen: Boolean,
    onToggleFillScreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    mediaContent: @Composable BoxScope.() -> Unit,
    topBarExtraContent: @Composable RowScope.(onInteract: () -> Unit) -> Unit = {},
    persistentOverlay: @Composable BoxScope.() -> Unit = {},
    // Optional unified fullscreen controls wired across all rooms
    mediaVolume: Float = 1.0f,
    isMediaMuted: Boolean = false,
    onMediaVolumeChange: ((Float) -> Unit)? = null,
    onToggleMediaMute: (() -> Unit)? = null,
    onToggleMic: (() -> Unit)? = null,
    onToggleCamera: (() -> Unit)? = null,
    onSendMessage: ((String) -> Unit)? = null,
    canSeek: Boolean = false,
    isLiveStream: Boolean = false,
    positionSec: Float = 0f,
    durationSec: Float = 0f,
    onSeekTo: ((Float) -> Unit)? = null,
    onSwitchCamera: (() -> Unit)? = null,
    canManageMembers: Boolean = false,
    onMemberAction: ((YouTubeRoomUser, String) -> Unit)? = null,
    gamesPanelContent: (@Composable ColumnScope.(onInteract: () -> Unit) -> Unit)? = null,
    // Optional fullscreen top-bar search box + dropdown results (YouTube, Movies/Cinema, M3U)
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
    onSearchSubmit: ((String) -> Unit)? = null,
    searchPlaceholder: String = "ابحث عن فيديو أو مقطع...",
    searchResults: List<FullscreenSearchResultItem> = emptyList(),
    isSearching: Boolean = false,
    onSelectSearchResult: ((FullscreenSearchResultItem) -> Unit)? = null,
    // Optional seek-bar live frame/storyboard preview providers
    previewThumbnailUrlProvider: ((Float) -> String)? = null,
    onGrabPreviewBitmap: (suspend (Float) -> Bitmap?)? = null,
    // Set false ONLY in Games Room so the emulator surface keeps direct touch input if needed
    interceptMediaTaps: Boolean = true,
    // Optional metadata for Portrait Live-Broadcast header (host name auto-detected from roomUsers if blank)
    roomTitle: String = "",
    hostName: String = "",
    // Optional dynamic video resolution selector (Auto / 4K / 1440p / 1080p / 720p / 480p / 360p / 240p)
    availableQualities: List<Int> = emptyList(),
    selectedQuality: Int = 0,
    onSelectQuality: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hostView = LocalView.current
    var isPortraitLiveMode by remember { mutableStateOf(false) }
    var portraitLayoutMode by remember { mutableIntStateOf(FullscreenHudPrefs.portraitLayoutMode(context)) }
    var portraitSelectedHeroUserId by remember { mutableStateOf<String?>(null) }
    ImmersiveLandscapeFullscreenEffect(active = true, portraitMode = isPortraitLiveMode)
    DisplayEnhancementEffect()

    LaunchedEffect(Unit) {
        ZegoCallManager.loadVoiceIsolationPref(context)
        DisplayEnhancementPrefs.ensureLoaded(context)
        LiveChatStylePrefs.ensureLoaded(context)
    }

    var showTopBar by remember { mutableStateOf(true) }
    var showFloatingTrigger by remember { mutableStateOf(true) }
    var showSettingsPopover by remember { mutableStateOf(false) }
    var showMembersPopover by remember { mutableStateOf(false) }
    var showGamesPopover by remember { mutableStateOf(false) }
    var showSearchPanel by remember { mutableStateOf(false) }
    var showChatStyleSheet by remember { mutableStateOf(false) }
    var isSearchFocused by remember { mutableStateOf(false) }
    var searchTypingNonce by remember { mutableIntStateOf(0) }
    var showFloatingComposer by remember { mutableStateOf(false) }
    var interactionNonce by remember { mutableIntStateOf(0) }

    // Bottom translucent seek bar + attached live thumb preview bubble state
    var showSeekBarPref by remember { mutableStateOf(FullscreenHudPrefs.showSeekBar(context)) }
    var showBottomSeekBar by remember { mutableStateOf(true) }
    var seekBarNonce by remember { mutableIntStateOf(0) }
    var isScrubbingBottomSeek by remember { mutableStateOf(false) }
    var bottomSeekScrubSec by remember { mutableFloatStateOf(0f) }
    var seekTrackWidthPx by remember { mutableIntStateOf(0) }
    var seekPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var showVoiceHud by remember { mutableStateOf(FullscreenHudPrefs.showVoice(context)) }
    var showCameraHud by remember { mutableStateOf(FullscreenHudPrefs.showCamera(context)) }
    var showChatHud by remember { mutableStateOf(FullscreenHudPrefs.showChat(context)) }
    var showMembersChip by remember { mutableStateOf(FullscreenHudPrefs.showMembersChip(context)) }
    var cameraHudAlpha by remember { mutableFloatStateOf(FullscreenHudPrefs.cameraAlpha(context)) }
    var cameraSizeMode by remember { mutableIntStateOf(FullscreenHudPrefs.cameraSizeMode(context)) }
    var cameraLayoutMode by remember { mutableIntStateOf(FullscreenHudPrefs.cameraLayoutMode(context)) }
    var voiceHudAlpha by remember { mutableFloatStateOf(FullscreenHudPrefs.voiceAlpha(context)) }
    var camGridOffsetX by remember { mutableFloatStateOf(0f) }
    var camGridOffsetY by remember { mutableFloatStateOf(0f) }
    var camBoxWidthPx by remember { mutableIntStateOf(0) }
    var camBoxHeightPx by remember { mutableIntStateOf(0) }
    var hasUserDraggedCamGrid by remember { mutableStateOf(false) }
    var hasInitializedCamGridPos by remember { mutableStateOf(false) }

    // Floating draggable composer state (TextFieldValue fixes Arabic RTL cursor jumping!)
    var composerFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var isComposerFocused by remember { mutableStateOf(false) }
    var composerTypingNonce by remember { mutableIntStateOf(0) }
    var rootWidthPx by remember { mutableIntStateOf(0) }
    var rootHeightPx by remember { mutableIntStateOf(0) }
    var composerWidthPx by remember { mutableIntStateOf(0) }
    var composerHeightPx by remember { mutableIntStateOf(0) }
    var composerOffsetX by remember { mutableFloatStateOf(0f) }
    var composerOffsetY by remember { mutableFloatStateOf(0f) }
    var hasInitializedComposerPos by remember { mutableStateOf(false) }

    val dismissKeyboardNow: () -> Unit = {
        isComposerFocused = false
        isSearchFocused = false
        try { focusManager.clearFocus(force = true) } catch (_: Throwable) {}
        try { keyboardController?.hide() } catch (_: Throwable) {}
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(hostView.windowToken, 0)
        } catch (_: Throwable) {}
    }

    // Auto-dismiss soft keyboard cleanly after 3 seconds of inactivity (composer OR top-bar search)
    LaunchedEffect(isComposerFocused, composerTypingNonce, showFloatingComposer, isSearchFocused, searchTypingNonce, showSearchPanel) {
        if ((isComposerFocused && showFloatingComposer) || (isSearchFocused && showSearchPanel)) {
            delay(3_000L)
            dismissKeyboardNow()
        }
    }

    val resetAutoHideTimer: () -> Unit = { interactionNonce++ }
    val resetSeekAutoHideTimer: () -> Unit = { seekBarNonce++ }

    // Auto-hide the top settings bar strictly after 5 seconds of inactivity (pause while any popover/search active)
    LaunchedEffect(showTopBar, showSettingsPopover, showMembersPopover, showGamesPopover, showSearchPanel, isSearchFocused, interactionNonce) {
        if (showTopBar && !showSettingsPopover && !showMembersPopover && !showGamesPopover && !showSearchPanel && !isSearchFocused) {
            delay(5_000L)
            showTopBar = false
        }
    }

    // Auto-hide bottom translucent seek bar strictly after 3 seconds of inactivity (pauses while scrubbing)
    LaunchedEffect(showBottomSeekBar, isScrubbingBottomSeek, seekBarNonce, showSeekBarPref) {
        if (showSeekBarPref && showBottomSeekBar && !isScrubbingBottomSeek) {
            delay(3_000L)
            showBottomSeekBar = false
        }
    }

    // Shared Room Heart reactions state (persists seamlessly across Portrait <-> Landscape rotation!)
    var roomHeartCount by remember { mutableIntStateOf(0) }
    val roomHeartParticles = remember { mutableStateListOf<RoomHeartParticle>() }
    val emitRoomHeart: (Float, Float, Int) -> Unit = { xFrac, yFrac, burst ->
        val safeBurst = burst.coerceIn(1, 4)
        roomHeartCount += safeBurst
        val palette = listOf(Color(0xFFEF4444), Color(0xFFFB7185), Color(0xFFEC4899), Color(0xFFF43F5E))
        repeat(safeBurst) { idx ->
            val id = System.nanoTime() + idx
            val jitterX = ((idx - (safeBurst - 1) / 2f) * 0.025f) + ((kotlin.random.Random.nextFloat() - 0.5f) * 0.03f)
            roomHeartParticles.add(
                RoomHeartParticle(
                    id = id,
                    startXFrac = (xFrac + jitterX).coerceIn(0.08f, 0.92f),
                    startYFrac = yFrac.coerceIn(0.18f, 0.88f),
                    color = palette[kotlin.random.Random.nextInt(palette.size)],
                    sizeDp = 22f + kotlin.random.Random.nextFloat() * 14f,
                    driftSign = if (kotlin.random.Random.nextBoolean()) 1f else -1f
                )
            )
        }
        while (roomHeartParticles.size > 26) {
            roomHeartParticles.removeAt(0)
        }
    }

    val onGrabPreviewBitmapState = rememberUpdatedState(onGrabPreviewBitmap)
    val previewThumbnailUrlProviderState = rememberUpdatedState(previewThumbnailUrlProvider)
    val seekPreviewStepSec = when {
        durationSec > 600f -> 6
        durationSec > 180f -> 4
        durationSec > 60f -> 2
        else -> 1
    }
    val targetPreviewBucketSec = ((bottomSeekScrubSec.toInt().coerceAtLeast(0)) / seekPreviewStepSec) * seekPreviewStepSec
    LaunchedEffect(isScrubbingBottomSeek, targetPreviewBucketSec) {
        if (!isScrubbingBottomSeek) {
            seekPreviewBitmap = null
            return@LaunchedEffect
        }
        // Instant <1ms nearest cached frame on frame 0 so scrubbing never feels delayed!
        SeekPreviewFrameEngine.findNearestCachedFrameForActiveStream(bottomSeekScrubSec)?.let { cached ->
            if (!cached.isRecycled) seekPreviewBitmap = cached
        }
        val grabber = onGrabPreviewBitmapState.value
        if (grabber != null) {
            try {
                val bmp = grabber(targetPreviewBucketSec.toFloat())
                if (isActive && bmp != null && !bmp.isRecycled) {
                    seekPreviewBitmap = bmp
                }
            } catch (_: Throwable) {
                // keep nearest/previous frame safely
            }
        }
    }

    val hostToken = remember { Any() }
    val roomUsersState = rememberUpdatedState(roomUsers)
    val chatMessagesState = rememberUpdatedState(chatMessages)
    val currentUserIdState = rememberUpdatedState(currentUserId)
    val isLocalTalkingState = rememberUpdatedState(isLocalTalking)
    val isLocalCameraActiveState = rememberUpdatedState(isLocalCameraActive)
    val isFillScreenState = rememberUpdatedState(isFillScreen)
    val onToggleFillScreenState = rememberUpdatedState(onToggleFillScreen)
    val onExitFullscreenState = rememberUpdatedState(onExitFullscreen)
    val mediaContentState = rememberUpdatedState(mediaContent)
    val topBarExtraContentState = rememberUpdatedState(topBarExtraContent)
    val persistentOverlayState = rememberUpdatedState(persistentOverlay)

    val mediaVolumeState = rememberUpdatedState(mediaVolume)
    val isMediaMutedState = rememberUpdatedState(isMediaMuted)
    val onMediaVolumeChangeState = rememberUpdatedState(onMediaVolumeChange)
    val onToggleMediaMuteState = rememberUpdatedState(onToggleMediaMute)
    val onToggleMicState = rememberUpdatedState(onToggleMic)
    val onToggleCameraState = rememberUpdatedState(onToggleCamera)
    val onSendMessageState = rememberUpdatedState(onSendMessage)
    val canSeekState = rememberUpdatedState(canSeek)
    val isLiveStreamState = rememberUpdatedState(isLiveStream)
    val positionSecState = rememberUpdatedState(positionSec)
    val durationSecState = rememberUpdatedState(durationSec)
    val onSeekToState = rememberUpdatedState(onSeekTo)
    val onSwitchCameraState = rememberUpdatedState(onSwitchCamera)
    val canManageMembersState = rememberUpdatedState(canManageMembers)
    val onMemberActionState = rememberUpdatedState(onMemberAction)
    val gamesPanelContentState = rememberUpdatedState(gamesPanelContent)
    val searchQueryState = rememberUpdatedState(searchQuery)
    val onSearchQueryChangeState = rememberUpdatedState(onSearchQueryChange)
    val onSearchSubmitState = rememberUpdatedState(onSearchSubmit)
    val searchPlaceholderState = rememberUpdatedState(searchPlaceholder)
    val searchResultsState = rememberUpdatedState(searchResults)
    val isSearchingState = rememberUpdatedState(isSearching)
    val onSelectSearchResultState = rememberUpdatedState(onSelectSearchResult)
    val roomTitleState = rememberUpdatedState(roomTitle)
    val hostNameState = rememberUpdatedState(hostName)
    val availableQualitiesState = rememberUpdatedState(availableQualities)
    val selectedQualityState = rememberUpdatedState(selectedQuality)
    val onSelectQualityState = rememberUpdatedState(onSelectQuality)

    // Reload independent HUD preferences & re-assert edge-to-edge immersive flags when rotating Portrait <-> Landscape
    LaunchedEffect(isPortraitLiveMode) {
        showSeekBarPref = FullscreenHudPrefs.showSeekBar(context, isPortrait = isPortraitLiveMode)
        showVoiceHud = FullscreenHudPrefs.showVoice(context, isPortrait = isPortraitLiveMode)
        showCameraHud = FullscreenHudPrefs.showCamera(context, isPortrait = isPortraitLiveMode)
        showChatHud = FullscreenHudPrefs.showChat(context, isPortrait = isPortraitLiveMode)
        showMembersChip = FullscreenHudPrefs.showMembersChip(context, isPortrait = isPortraitLiveMode)
        cameraHudAlpha = FullscreenHudPrefs.cameraAlpha(context, isPortrait = isPortraitLiveMode)
        cameraSizeMode = FullscreenHudPrefs.cameraSizeMode(context, isPortrait = isPortraitLiveMode)
        cameraLayoutMode = FullscreenHudPrefs.cameraLayoutMode(context, isPortrait = isPortraitLiveMode)
        voiceHudAlpha = FullscreenHudPrefs.voiceAlpha(context, isPortrait = isPortraitLiveMode)

        val activity = findHostActivityForFullscreen(context)
        delay(150L)
        configureImmersiveFullscreenWindow(activity?.window, enable = true, isDialogWindow = false)
        delay(350L)
        configureImmersiveFullscreenWindow(activity?.window, enable = true, isDialogWindow = false)
    }

    // Mount directly inside RootAppShell's root Box outside Scaffold (zero Dialog window margins!)
    DisposableEffect(hostToken) {
        FullscreenOverlayHost.ownerToken = hostToken
        FullscreenOverlayHost.onBackPressed = {
            when {
                isComposerFocused || isSearchFocused -> dismissKeyboardNow()
                showSearchPanel -> {
                    dismissKeyboardNow()
                    showSearchPanel = false
                }
                showSettingsPopover -> showSettingsPopover = false
                showMembersPopover -> showMembersPopover = false
                showGamesPopover -> showGamesPopover = false
                showFloatingComposer -> {
                    dismissKeyboardNow()
                    showFloatingComposer = false
                }
                else -> onExitFullscreenState.value()
            }
        }
        FullscreenOverlayHost.content = {
            val voiceIsolationMode = ZegoCallManager.voiceIsolationModeState
            val isHeadsetConnected = ZegoCallManager.isHeadsetConnectedState
            val duckFactorNow = ZegoCallManager.mediaDuckFactorState

            if (isPortraitLiveMode) {
                SharedPortraitLiveBroadcastContent(
                    roomUsers = roomUsersState.value,
                    chatMessages = chatMessagesState.value,
                    currentUserId = currentUserIdState.value,
                    roomTitle = roomTitleState.value,
                    hostNameOverride = hostNameState.value,
                    isLocalTalking = isLocalTalkingState.value,
                    isLocalCameraActive = isLocalCameraActiveState.value,
                    isFillScreen = isFillScreenState.value,
                    portraitLayoutMode = portraitLayoutMode,
                    onPortraitLayoutChange = { next ->
                        portraitLayoutMode = next
                        FullscreenHudPrefs.setPortraitLayoutMode(context, next)
                    },
                    selectedHeroUserId = portraitSelectedHeroUserId,
                    onSelectHeroUserId = { id -> portraitSelectedHeroUserId = id },
                    cameraSizeMode = cameraSizeMode,
                    onCameraSizeChange = { m ->
                        cameraSizeMode = m
                        FullscreenHudPrefs.setCameraSizeMode(context, m, isPortrait = true)
                    },
                    cameraLayoutMode = cameraLayoutMode,
                    onCameraLayoutChange = { m ->
                        cameraLayoutMode = m
                        FullscreenHudPrefs.setCameraLayoutMode(context, m, isPortrait = true)
                    },
                    cameraHudAlpha = cameraHudAlpha,
                    onCameraAlphaChange = { a ->
                        cameraHudAlpha = a
                        FullscreenHudPrefs.setCameraAlpha(context, a, isPortrait = true)
                    },
                    showSeekBarPref = showSeekBarPref,
                    onToggleSeekBarPref = {
                        val next = !showSeekBarPref
                        showSeekBarPref = next
                        FullscreenHudPrefs.setShowSeekBar(context, next, isPortrait = true)
                    },
                    onToggleFillScreen = { onToggleFillScreenState.value() },
                    onRotateToLandscape = {
                        dismissKeyboardNow()
                        isPortraitLiveMode = false
                    },
                    onExitFullscreen = {
                        dismissKeyboardNow()
                        onExitFullscreenState.value()
                    },
                    mediaContent = mediaContentState.value,
                    mediaVolume = mediaVolumeState.value,
                    isMediaMuted = isMediaMutedState.value,
                    onMediaVolumeChange = onMediaVolumeChangeState.value,
                    onToggleMediaMute = onToggleMediaMuteState.value,
                    onToggleMic = onToggleMicState.value,
                    onToggleCamera = onToggleCameraState.value,
                    onSwitchOwnCamera = onSwitchCameraState.value,
                    onSendMessage = onSendMessageState.value,
                    canSeek = canSeekState.value,
                    isLiveStream = isLiveStreamState.value,
                    positionSec = positionSecState.value,
                    durationSec = durationSecState.value,
                    onSeekTo = onSeekToState.value,
                    previewThumbnailUrlProvider = previewThumbnailUrlProviderState.value,
                    onGrabPreviewBitmap = onGrabPreviewBitmapState.value,
                    canManageMembers = canManageMembersState.value,
                    onMemberAction = onMemberActionState.value,
                    availableQualities = availableQualitiesState.value,
                    selectedQuality = selectedQualityState.value,
                    onSelectQuality = onSelectQualityState.value,
                    gamesPanelContent = gamesPanelContentState.value,
                    persistentOverlay = persistentOverlayState.value,
                    interceptMediaTaps = interceptMediaTaps,
                    heartCount = roomHeartCount,
                    heartParticles = roomHeartParticles,
                    onEmitHeart = emitRoomHeart,
                    onRemoveHeartParticle = { pid -> roomHeartParticles.removeAll { it.id == pid } }
                )
            } else {
            // Physical LTR outer frame so the Social HUD is guaranteed on the PHYSICAL LEFT side
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .onSizeChanged { size ->
                            rootWidthPx = size.width
                            rootHeightPx = size.height
                            if (!hasInitializedComposerPos && size.width > 0 && size.height > 0) {
                                hasInitializedComposerPos = true
                                val marginPx = with(density) { 16.dp.toPx() }
                                val estW = with(density) { 268.dp.toPx() }
                                val estH = with(density) { 64.dp.toPx() }
                                composerOffsetX = ((size.width - estW) / 2f).coerceAtLeast(marginPx)
                                composerOffsetY = (size.height - estH - marginPx * 1.4f).coerceAtLeast(marginPx)
                            } else if (size.width > 0 && size.height > 0) {
                                val maxX = (size.width - composerWidthPx).coerceAtLeast(0).toFloat()
                                val maxY = (size.height - composerHeightPx).coerceAtLeast(0).toFloat()
                                composerOffsetX = composerOffsetX.coerceIn(0f, maxX)
                                composerOffsetY = composerOffsetY.coerceIn(0f, maxY)
                            }
                            if (!hasUserDraggedCamGrid && size.width > 0 && size.height > 0) {
                                val rightMarginPx = with(density) { 12.dp.toPx() }
                                val bottomClearPx = with(density) { 58.dp.toPx() } // Slightly above bottom seek bar!
                                val estCamW = if (camBoxWidthPx > 0) camBoxWidthPx.toFloat() else with(density) { 116.dp.toPx() }
                                val estCamH = if (camBoxHeightPx > 0) camBoxHeightPx.toFloat() else with(density) { 110.dp.toPx() }
                                camGridOffsetX = (size.width - estCamW - rightMarginPx).coerceAtLeast(0f)
                                camGridOffsetY = (size.height - estCamH - bottomClearPx).coerceAtLeast(0f)
                                hasInitializedCamGridPos = true
                            }
                        }
                        .pointerInput(hostToken) {
                            detectTapGestures(
                                onTap = {
                                    if (isComposerFocused || isSearchFocused) {
                                        dismissKeyboardNow()
                                        return@detectTapGestures
                                    }
                                    dismissKeyboardNow()
                                    // Any tap on empty screen reveals the translucent bottom seek bar for 3 seconds
                                    if (showSeekBarPref && canSeekState.value && !isLiveStreamState.value &&
                                        onSeekToState.value != null && durationSecState.value > 1.5f
                                    ) {
                                        showBottomSeekBar = true
                                        resetSeekAutoHideTimer()
                                    }
                                    when {
                                        showSearchPanel -> {
                                            showSearchPanel = false
                                            resetAutoHideTimer()
                                        }
                                        showSettingsPopover -> {
                                            showSettingsPopover = false
                                            resetAutoHideTimer()
                                        }
                                        showMembersPopover -> {
                                            showMembersPopover = false
                                            resetAutoHideTimer()
                                        }
                                        showGamesPopover -> {
                                            showGamesPopover = false
                                            resetAutoHideTimer()
                                        }
                                        showTopBar -> {
                                            showTopBar = false
                                            showFloatingTrigger = false
                                        }
                                        showFloatingTrigger -> {
                                            showFloatingTrigger = false
                                        }
                                        else -> {
                                            showFloatingTrigger = true
                                        }
                                    }
                                }
                            )
                        }
                ) {
                    // 1. True edge-to-edge media/game surface filling 100% of screen bounds + live GPU clarity enhancement
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .displayClarityFilter(DisplayEnhancementPrefs.clarityState)
                    ) {
                        mediaContentState.value(this)
                    }

                    // 1b. Passive tap-catcher right ABOVE media/WebView so YouTube WebView NEVER swallows screen taps!
                    if (interceptMediaTaps) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(hostToken) {
                                    detectTapGestures(
                                        onTap = {
                                            if (isComposerFocused || isSearchFocused) {
                                                dismissKeyboardNow()
                                                return@detectTapGestures
                                            }
                                            dismissKeyboardNow()
                                            if (showSeekBarPref && canSeekState.value && !isLiveStreamState.value &&
                                                onSeekToState.value != null && durationSecState.value > 1.5f
                                            ) {
                                                showBottomSeekBar = true
                                                resetSeekAutoHideTimer()
                                            }
                                            when {
                                                showSearchPanel -> {
                                                    showSearchPanel = false
                                                    resetAutoHideTimer()
                                                }
                                                showSettingsPopover -> {
                                                    showSettingsPopover = false
                                                    resetAutoHideTimer()
                                                }
                                                showMembersPopover -> {
                                                    showMembersPopover = false
                                                    resetAutoHideTimer()
                                                }
                                                showGamesPopover -> {
                                                    showGamesPopover = false
                                                    resetAutoHideTimer()
                                                }
                                                showTopBar -> {
                                                    showTopBar = false
                                                    showFloatingTrigger = false
                                                }
                                                showFloatingTrigger -> {
                                                    showFloatingTrigger = false
                                                }
                                                else -> {
                                                    showFloatingTrigger = true
                                                }
                                            }
                                        }
                                    )
                                }
                        )
                    }

                    // 1c. Smooth vertical edge drag gestures: RIGHT = Volume, LEFT = Brightness (+ double-tap -10s/+10s seek / center hearts / long-press message composer)
                    FullscreenEdgeGestureOverlay(
                        mediaVolume = mediaVolumeState.value,
                        onMediaVolumeChange = onMediaVolumeChangeState.value,
                        enabled = true,
                        edgeOnly = !interceptMediaTaps,
                        canDoubleTapSeek = interceptMediaTaps && canSeekState.value && !isLiveStreamState.value &&
                            onSeekToState.value != null && durationSecState.value > 1.5f,
                        currentPositionSec = positionSecState.value,
                        durationSec = durationSecState.value,
                        onSeekTo = onSeekToState.value,
                        onDoubleTapCenter = if (interceptMediaTaps) { xFrac, yFrac ->
                            emitRoomHeart(xFrac, yFrac, 2)
                        } else null,
                        onLongPress = if (interceptMediaTaps && onSendMessageState.value != null) {
                            {
                                showSettingsPopover = false
                                showMembersPopover = false
                                showGamesPopover = false
                                showSearchPanel = false
                                showChatStyleSheet = false
                                showFloatingComposer = true
                            }
                        } else null,
                        modifier = Modifier.fillMaxSize()
                    )

                    // 1d. Floating animated Red Heart reactions overlay in Landscape
                    FloatingHeartsOverlay(
                        particles = roomHeartParticles,
                        onParticleFinished = { pid -> roomHeartParticles.removeAll { it.id == pid } },
                        modifier = Modifier.fillMaxSize()
                    )

                    // 2. Physical LEFT-side smart social HUD (active speakers ONLY)
                    SharedLeftSideSmartSocialHud(
                        roomUsers = roomUsersState.value,
                        chatMessages = chatMessagesState.value,
                        currentUserId = currentUserIdState.value,
                        isLocalTalking = isLocalTalkingState.value,
                        isLocalCameraActive = isLocalCameraActiveState.value,
                        showVoice = showVoiceHud,
                        showCameras = showCameraHud,
                        showChat = showChatHud,
                        voiceAlpha = voiceHudAlpha,
                        onToggleOwnMic = onToggleMicState.value,
                        onSwitchOwnCamera = onSwitchCameraState.value,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = 12.dp,
                                top = if (showTopBar) 50.dp else 12.dp
                            )
                    )

                    // 2b. Borderless, lightly-shaded, freely draggable live chat box (always clear of gamepad buttons!)
                    if (showChatHud && !showChatStyleSheet) {
                        SharedDraggableLiveChatBox(
                            roomUsers = roomUsersState.value,
                            chatMessages = chatMessagesState.value,
                            isLandscape = true,
                            avoidBottomGamepad = gamesPanelContentState.value != null,
                            rootWidthPx = rootWidthPx,
                            rootHeightPx = rootHeightPx,
                            defaultTopReserveDp = if (showTopBar) 54.dp else 14.dp,
                            defaultBottomReserveDp = if (gamesPanelContentState.value != null) 186.dp else 64.dp,
                            onOpenSettings = {
                                showSettingsPopover = false
                                showMembersPopover = false
                                showGamesPopover = false
                                showSearchPanel = false
                                showChatStyleSheet = true
                            }
                        )
                    }

                    // 3. Persistent overlay (Games Room gamepad/joystick stays visible even when top bar hides!)
                    persistentOverlayState.value(this)

                    // 3b. Unified Freely-Draggable Multi-Camera Grid Box (ABOVE touch-catcher & HUD, anchored BOTTOM-RIGHT above seek bar!)
                    if (showCameraHud) {
                        SharedDraggableCamerasGridBox(
                            roomUsers = roomUsersState.value,
                            currentUserId = currentUserIdState.value,
                            isLocalTalking = isLocalTalkingState.value,
                            isLocalCameraActive = isLocalCameraActiveState.value,
                            cameraAlpha = cameraHudAlpha,
                            cameraSizeMode = cameraSizeMode,
                            cameraLayoutMode = cameraLayoutMode,
                            rootWidthPx = rootWidthPx,
                            rootHeightPx = rootHeightPx,
                            offsetX = camGridOffsetX,
                            offsetY = camGridOffsetY,
                            onOffsetChange = { nx, ny ->
                                camGridOffsetX = nx
                                camGridOffsetY = ny
                            },
                            onBoxSizeChanged = { bw, bh ->
                                camBoxWidthPx = bw
                                camBoxHeightPx = bh
                                if (!hasUserDraggedCamGrid && rootWidthPx > 0 && rootHeightPx > 0 && bw > 0 && bh > 0) {
                                    val rightMarginPx = with(density) { 12.dp.toPx() }
                                    val bottomClearPx = with(density) { 58.dp.toPx() }
                                    camGridOffsetX = (rootWidthPx - bw - rightMarginPx).coerceAtLeast(0f)
                                    camGridOffsetY = (rootHeightPx - bh - bottomClearPx).coerceAtLeast(0f)
                                    hasInitializedCamGridPos = true
                                }
                            },
                            onUserDragStarted = {
                                hasUserDraggedCamGrid = true
                            },
                            onToggleOwnMic = onToggleMicState.value,
                            onSwitchOwnCamera = onSwitchCameraState.value
                        )
                    }

                    // 4. Tiny light icon-only floating trigger button (no text!) near top edge
                    AnimatedVisibility(
                        visible = showFloatingTrigger && !showTopBar,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(180)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF0F172A).copy(alpha = 0.50f),
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable {
                                    showTopBar = true
                                    showFloatingTrigger = true
                                    resetAutoHideTimer()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = "إظهار الإعدادات",
                                    tint = Color.White.copy(alpha = 0.92f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    // 5. Sleek auto-hiding Top Settings Bar + optional precise Seek Bar directly below it
                    AnimatedVisibility(
                        visible = showTopBar,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
                        exit = fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 2 },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Exit Fullscreen
                                    FullscreenIconChip(
                                        icon = Icons.Default.FullscreenExit,
                                        contentDescription = "تصغير",
                                        size = 31.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            showSettingsPopover = false
                                            resetAutoHideTimer()
                                            onExitFullscreenState.value()
                                        }
                                    )

                                    // Aspect Fill / Fit toggle
                                    FullscreenIconChip(
                                        icon = if (isFillScreenState.value) Icons.Default.FitScreen else Icons.Default.AspectRatio,
                                        contentDescription = if (isFillScreenState.value) "ملء الشاشة الكامل" else "الأبعاد الأصلية",
                                        active = isFillScreenState.value,
                                        size = 31.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            resetAutoHideTimer()
                                            onToggleFillScreenState.value()
                                        }
                                    )

                                    // Switch to TikTok-style Portrait Fullscreen Live-Broadcast mode
                                    FullscreenIconChip(
                                        icon = Icons.Default.StayCurrentPortrait,
                                        contentDescription = "وضع البث العمودي",
                                        active = false,
                                        activeColor = Color(0xFFEC4899),
                                        size = 31.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            showSettingsPopover = false
                                            showMembersPopover = false
                                            showGamesPopover = false
                                            showSearchPanel = false
                                            dismissKeyboardNow()
                                            isPortraitLiveMode = true
                                        }
                                    )

                                    // Room-specific slot (Controller switcher in Games / Play-Pause / Browser in Video rooms)
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        topBarExtraContentState.value(this, resetAutoHideTimer)

                                        // Sleek top-bar search pill (YouTube / Movies / Cinema / M3U)
                                        if (onSearchQueryChangeState.value != null) {
                                            Surface(
                                                onClick = {
                                                    resetAutoHideTimer()
                                                    showSettingsPopover = false
                                                    showMembersPopover = false
                                                    showGamesPopover = false
                                                    showSearchPanel = !showSearchPanel
                                                    if (!showSearchPanel) dismissKeyboardNow()
                                                },
                                                shape = RoundedCornerShape(50),
                                                color = if (showSearchPanel) Color(0xFF2563EB).copy(alpha = 0.88f) else Color(0xCC0F172A),
                                                border = BorderStroke(
                                                    0.9.dp,
                                                    if (showSearchPanel) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.28f)
                                                ),
                                                modifier = Modifier
                                                    .height(31.dp)
                                                    .widthIn(min = 104.dp, max = 186.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Search,
                                                        contentDescription = "بحث",
                                                        tint = Color.White.copy(alpha = 0.92f),
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = searchQueryState.value.ifBlank { searchPlaceholderState.value },
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = if (searchQueryState.value.isNotBlank()) Color.White else Color.White.copy(alpha = 0.68f),
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Sleek Heart Counter & quick Red Heart reaction button in Landscape Top Bar
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color(0xFF0F172A).copy(alpha = 0.72f),
                                        border = BorderStroke(1.dp, Color(0xFFFB7185).copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .height(31.dp)
                                            .clip(RoundedCornerShape(50))
                                            .clickable {
                                                resetAutoHideTimer()
                                                emitRoomHeart(0.5f, 0.74f, 1)
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Favorite,
                                                contentDescription = "إعجاب بالقلب",
                                                tint = Color(0xFFFB7185),
                                                modifier = Modifier.size(13.5.dp)
                                            )
                                            Text(
                                                text = formatHeartCount(roomHeartCount),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }

                                    // Members Count & Permissions chip (controlled by show/hide toggle in settings)
                                    if (showMembersChip) {
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = if (showMembersPopover) Color(0xFF2563EB).copy(alpha = 0.88f) else Color(0xFF0F172A).copy(alpha = 0.72f),
                                            border = BorderStroke(1.dp, if (showMembersPopover) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.22f)),
                                            modifier = Modifier
                                                .height(31.dp)
                                                .clip(RoundedCornerShape(50))
                                                .clickable {
                                                    resetAutoHideTimer()
                                                    showSettingsPopover = false
                                                    showGamesPopover = false
                                                    showSearchPanel = false
                                                    showMembersPopover = !showMembersPopover
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Group,
                                                    contentDescription = "الأعضاء والصلاحيات",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "${roomUsersState.value.size}",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    fontFamily = TajawalFontFamily
                                                )
                                            }
                                        }
                                    }

                                    // Games-ONLY Settings button (Players P1/P2 + FPS/Frames + Processing + Speed)
                                    if (gamesPanelContentState.value != null) {
                                        FullscreenIconChip(
                                            icon = Icons.Default.SportsEsports,
                                            contentDescription = "إعدادات اللاعبين والفريمات",
                                            active = showGamesPopover,
                                            activeColor = Color(0xFF7C3AED),
                                            size = 31.dp,
                                            iconSize = 16.dp,
                                            onClick = {
                                                resetAutoHideTimer()
                                                showSettingsPopover = false
                                                showMembersPopover = false
                                                showSearchPanel = false
                                                showGamesPopover = !showGamesPopover
                                            }
                                        )
                                    }

                                    // Quick Mic toggle
                                    if (onToggleMicState.value != null) {
                                        FullscreenIconChip(
                                            icon = if (isLocalTalkingState.value) Icons.Default.Mic else Icons.Default.MicOff,
                                            contentDescription = if (isLocalTalkingState.value) "كتم المايك" else "تحدث بالمايك",
                                            active = isLocalTalkingState.value,
                                            activeColor = Color(0xFF10B981),
                                            size = 31.dp,
                                            iconSize = 16.dp,
                                            onClick = {
                                                resetAutoHideTimer()
                                                onToggleMicState.value?.invoke()
                                            }
                                        )
                                    }

                                    // Quick Camera toggle
                                    if (onToggleCameraState.value != null) {
                                        FullscreenIconChip(
                                            icon = if (isLocalCameraActiveState.value) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                            contentDescription = if (isLocalCameraActiveState.value) "إغلاق الكاميرا" else "تشغيل الكاميرا",
                                            active = isLocalCameraActiveState.value,
                                            activeColor = Color(0xFF2563EB),
                                            size = 31.dp,
                                            iconSize = 16.dp,
                                            onClick = {
                                                resetAutoHideTimer()
                                                onToggleCameraState.value?.invoke()
                                            }
                                        )
                                    }

                                    // Floating Draggable Message Composer toggle
                                    if (onSendMessageState.value != null) {
                                        FullscreenIconChip(
                                            icon = if (showFloatingComposer) Icons.Default.SpeakerNotesOff else Icons.Default.Edit,
                                            contentDescription = if (showFloatingComposer) "إخفاء مربع الرسالة" else "كتابة رسالة",
                                            active = showFloatingComposer,
                                            activeColor = Color(0xFF3B82F6),
                                            size = 31.dp,
                                            iconSize = 15.dp,
                                            onClick = {
                                                resetAutoHideTimer()
                                                if (showFloatingComposer) dismissKeyboardNow()
                                                showFloatingComposer = !showFloatingComposer
                                            }
                                        )
                                    }

                                    // Chat font/color/opacity/auto-hide studio toggle
                                    FullscreenIconChip(
                                        icon = Icons.Default.TextFormat,
                                        contentDescription = "إعدادات الدردشة والخط",
                                        active = showChatStyleSheet,
                                        activeColor = Color(0xFF7C3AED),
                                        size = 31.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            resetAutoHideTimer()
                                            showSettingsPopover = false
                                            showMembersPopover = false
                                            showGamesPopover = false
                                            showSearchPanel = false
                                            showChatStyleSheet = !showChatStyleSheet
                                        }
                                    )

                                    // Audio, Volume, Smart Isolation & HUD Settings Popover toggle
                                    FullscreenIconChip(
                                        icon = Icons.Default.Tune,
                                        contentDescription = "إعدادات الصوت والغرفة",
                                        active = showSettingsPopover,
                                        activeColor = Color(0xFF2563EB),
                                        size = 31.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            resetAutoHideTimer()
                                            showMembersPopover = false
                                            showGamesPopover = false
                                            showSearchPanel = false
                                            showSettingsPopover = !showSettingsPopover
                                        }
                                    )

                                    // Quick hide top bar immediately
                                    FullscreenIconChip(
                                        icon = Icons.Default.ExpandLess,
                                        contentDescription = "إخفاء الشريط",
                                        size = 29.dp,
                                        iconSize = 16.dp,
                                        onClick = {
                                            showSettingsPopover = false
                                            showMembersPopover = false
                                            showGamesPopover = false
                                            showSearchPanel = false
                                            dismissKeyboardNow()
                                            showTopBar = false
                                            showFloatingTrigger = true
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 6. Sleek Settings Popover (Volume Slider + Smart Voice Isolation + Mic/Cam + HUD visibility + Display Brightness/Clarity)
                    AnimatedVisibility(
                        visible = showTopBar && showSettingsPopover,
                        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.94f),
                        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.94f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                top = 46.dp,
                                end = 12.dp
                            )
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xE80B1220),
                                border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.42f)),
                                shadowElevation = 12.dp,
                                modifier = Modifier
                                    .width(276.dp)
                                    .heightIn(max = 266.dp)
                                    .pointerInput(Unit) {
                                        // Consume taps inside popover so background tap-to-hide doesn't trigger
                                        detectTapGestures { resetAutoHideTimer() }
                                    }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .padding(11.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    // Header
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "إعدادات الصوت والغرفة",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            fontFamily = TajawalFontFamily
                                        )
                                        IconButton(
                                            onClick = { showSettingsPopover = false },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(15.dp))
                                        }
                                    }

                                    // Volume Slider
                                    if (onMediaVolumeChangeState.value != null || onToggleMediaMuteState.value != null) {
                                        val effVol = if (isMediaMutedState.value) 0f else mediaVolumeState.value.coerceIn(0f, 1f)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (effVol <= 0.01f) Icons.Default.VolumeOff else if (effVol > 0.5f) Icons.Default.VolumeUp else Icons.Default.VolumeDown,
                                                        contentDescription = null,
                                                        tint = if (effVol <= 0.01f) Color(0xFFEF4444) else Color(0xFF60A5FA),
                                                        modifier = Modifier
                                                            .size(16.dp)
                                                            .clickable {
                                                                resetAutoHideTimer()
                                                                onToggleMediaMuteState.value?.invoke()
                                                            }
                                                    )
                                                    Text(
                                                        text = "صوت الفيديو / اللعبة",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color.White.copy(alpha = 0.9f),
                                                        fontFamily = TajawalFontFamily
                                                    )
                                                }
                                                Text(
                                                    text = if (duckFactorNow < 0.99f && effVol > 0.01f)
                                                        "${(effVol * 100).toInt()}% (معزول)"
                                                    else "${(effVol * 100).toInt()}%",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (duckFactorNow < 0.99f) Color(0xFF34D399) else Color(0xFF93C5FD),
                                                    fontFamily = TajawalFontFamily
                                                )
                                            }
                                            if (onMediaVolumeChangeState.value != null) {
                                                Slider(
                                                    value = effVol,
                                                    onValueChange = { v ->
                                                        resetAutoHideTimer()
                                                        onMediaVolumeChangeState.value?.invoke(v.coerceIn(0f, 1f))
                                                    },
                                                    valueRange = 0f..1f,
                                                    modifier = Modifier.fillMaxWidth().height(24.dp),
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = Color(0xFF60A5FA),
                                                        activeTrackColor = Color(0xFF3B82F6),
                                                        inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                                                    )
                                                )
                                            }
                                        }
                                    }

                                    // Smart Voice Isolation (Prevents media echo leaking into peer's ears)
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "عزل صوت الفيديو عن المايك",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White.copy(alpha = 0.9f),
                                                fontFamily = TajawalFontFamily
                                            )
                                            if (isHeadsetConnected) {
                                                Text(
                                                    text = "سماعة",
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF34D399),
                                                    fontFamily = TajawalFontFamily
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            val isoOptions = listOf(
                                                ZegoCallManager.VOICE_ISOLATION_SMART_DUCK to "عزل ذكي",
                                                ZegoCallManager.VOICE_ISOLATION_STRICT_MUTE to "كتم بالكلام",
                                                ZegoCallManager.VOICE_ISOLATION_OFF to "إيقاف"
                                            )
                                            isoOptions.forEach { (mode, label) ->
                                                val sel = voiceIsolationMode == mode
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        ZegoCallManager.setVoiceIsolationMode(context, mode)
                                                    },
                                                    shape = RoundedCornerShape(9.dp),
                                                    color = if (sel) Color(0xFF2563EB).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f),
                                                    border = BorderStroke(0.8.dp, if (sel) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.16f)),
                                                    modifier = Modifier.weight(1f).height(26.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = label,
                                                            fontSize = 8.8.sp,
                                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                            color = Color.White,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Quick Mic & Camera buttons inside settings
                                    if (onToggleMicState.value != null || onToggleCameraState.value != null) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (onToggleMicState.value != null) {
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        onToggleMicState.value?.invoke()
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isLocalTalkingState.value) Color(0xFF059669) else Color.White.copy(alpha = 0.10f),
                                                    border = BorderStroke(0.8.dp, if (isLocalTalkingState.value) Color(0xFF6EE7B7) else Color.White.copy(alpha = 0.18f)),
                                                    modifier = Modifier.weight(1f).height(30.dp)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.Center,
                                                        modifier = Modifier.padding(horizontal = 4.dp)
                                                    ) {
                                                        Icon(
                                                            if (isLocalTalkingState.value) Icons.Default.Mic else Icons.Default.MicOff,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = if (isLocalTalkingState.value) "المايك شغال" else "تشغيل المايك",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                            if (onToggleCameraState.value != null) {
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        onToggleCameraState.value?.invoke()
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isLocalCameraActiveState.value) Color(0xFF2563EB) else Color.White.copy(alpha = 0.10f),
                                                    border = BorderStroke(0.8.dp, if (isLocalCameraActiveState.value) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.18f)),
                                                    modifier = Modifier.weight(1f).height(30.dp)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.Center,
                                                        modifier = Modifier.padding(horizontal = 4.dp)
                                                    ) {
                                                        Icon(
                                                            if (isLocalCameraActiveState.value) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = if (isLocalCameraActiveState.value) "الكاميرا شغالة" else "تشغيل الكاميرا",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color.White,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Left-side Social HUD visibility toggles
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val hudToggles = listOf(
                                            Triple("المتكلمين", showVoiceHud) {
                                                val next = !showVoiceHud; showVoiceHud = next; FullscreenHudPrefs.setShowVoice(context, next, isPortrait = false)
                                            },
                                            Triple("الكاميرات", showCameraHud) {
                                                val next = !showCameraHud; showCameraHud = next; FullscreenHudPrefs.setShowCamera(context, next, isPortrait = false)
                                            },
                                            Triple("الرسائل", showChatHud) {
                                                val next = !showChatHud; showChatHud = next; FullscreenHudPrefs.setShowChat(context, next, isPortrait = false)
                                            },
                                            Triple("الأعضاء", showMembersChip) {
                                                val next = !showMembersChip; showMembersChip = next; FullscreenHudPrefs.setShowMembersChip(context, next, isPortrait = false)
                                                if (!next) showMembersPopover = false
                                            },
                                            Triple("التقديم", showSeekBarPref) {
                                                val next = !showSeekBarPref
                                                showSeekBarPref = next
                                                FullscreenHudPrefs.setShowSeekBar(context, next, isPortrait = false)
                                                if (next) {
                                                    showBottomSeekBar = true
                                                    resetSeekAutoHideTimer()
                                                } else {
                                                    showBottomSeekBar = false
                                                }
                                            }
                                        )
                                        hudToggles.forEach { (label, active, onClick) ->
                                            Surface(
                                                onClick = {
                                                    resetAutoHideTimer()
                                                    onClick()
                                                },
                                                shape = RoundedCornerShape(9.dp),
                                                color = if (active) Color(0xFF1D4ED8).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f),
                                                border = BorderStroke(0.8.dp, if (active) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.14f)),
                                                modifier = Modifier.weight(1f).height(26.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = label,
                                                        fontSize = 7.3.sp,
                                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                        color = Color.White,
                                                        fontFamily = TajawalFontFamily,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Dynamic Video Resolution / Quality Selector (YouTube, M3U, Movies, TV)
                                    val qualityOpts = availableQualitiesState.value
                                    val qualitySetter = onSelectQualityState.value
                                    if (qualitySetter != null && qualityOpts.isNotEmpty()) {
                                        SharedQualitySelectorRow(
                                            availableQualities = qualityOpts,
                                            selectedQuality = selectedQualityState.value,
                                            onSelectQuality = { q ->
                                                resetAutoHideTimer()
                                                qualitySetter(q)
                                            }
                                        )
                                    }

                                    // Transparency / Opacity sliders for Cameras Box & Voice Box
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "شفافية مربع الكاميرات",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White.copy(alpha = 0.88f),
                                                fontFamily = TajawalFontFamily
                                            )
                                            Text(
                                                text = "${(cameraHudAlpha * 100).toInt()}%",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF93C5FD),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                        Slider(
                                            value = cameraHudAlpha,
                                            onValueChange = { v ->
                                                resetAutoHideTimer()
                                                val c = v.coerceIn(0.25f, 1.0f)
                                                cameraHudAlpha = c
                                                FullscreenHudPrefs.setCameraAlpha(context, c, isPortrait = false)
                                            },
                                            valueRange = 0.25f..1.0f,
                                            modifier = Modifier.fillMaxWidth().height(20.dp),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFF60A5FA),
                                                activeTrackColor = Color(0xFF3B82F6),
                                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                                            )
                                        )

                                        // Camera size mode selector (Small / Medium / Large)
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "حجم الكاميرات:",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White.copy(alpha = 0.85f),
                                                fontFamily = TajawalFontFamily
                                            )
                                            val sizeOptions = listOf(
                                                FullscreenHudPrefs.CAMERA_SIZE_SMALL to "صغير",
                                                FullscreenHudPrefs.CAMERA_SIZE_MEDIUM to "وسط",
                                                FullscreenHudPrefs.CAMERA_SIZE_LARGE to "كبير"
                                            )
                                            sizeOptions.forEach { (mode, label) ->
                                                val sel = cameraSizeMode == mode
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        cameraSizeMode = mode
                                                        FullscreenHudPrefs.setCameraSizeMode(context, mode, isPortrait = false)
                                                    },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (sel) Color(0xFF2563EB).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f),
                                                    border = BorderStroke(0.8.dp, if (sel) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.14f)),
                                                    modifier = Modifier.weight(1f).height(23.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = label,
                                                            fontSize = 8.2.sp,
                                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                            color = Color.White,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // Pro Broadcast Camera Layouts (keep all previous sizes + add 7 pro broadcast modes!)
                                        Text(
                                            text = "تقسيم الكاميرات الاحترافي:",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White.copy(alpha = 0.85f),
                                            fontFamily = TajawalFontFamily,
                                            modifier = Modifier.padding(top = 3.dp)
                                        )
                                        val broadcastLayouts = listOf(
                                            FullscreenHudPrefs.CAM_LAYOUT_GRID to "شبكة",
                                            FullscreenHudPrefs.CAM_LAYOUT_HOST_BIG to "المضيف كبير",
                                            FullscreenHudPrefs.CAM_LAYOUT_DUAL_BIG to "كاميرتان",
                                            FullscreenHudPrefs.CAM_LAYOUT_SPEAKER_BIG to "المتحدث كبير",
                                            FullscreenHudPrefs.CAM_LAYOUT_VERTICAL_STRIP to "عمودي",
                                            FullscreenHudPrefs.CAM_LAYOUT_HORIZONTAL_STRIP to "أفقي",
                                            FullscreenHudPrefs.CAM_LAYOUT_PIP_STACK to "داخل صورة"
                                        )
                                        LazyRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            items(broadcastLayouts) { (mode, label) ->
                                                val sel = cameraLayoutMode == mode
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        cameraLayoutMode = mode
                                                        FullscreenHudPrefs.setCameraLayoutMode(context, mode, isPortrait = false)
                                                    },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (sel) Color(0xFF7C3AED).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.08f),
                                                    border = BorderStroke(0.8.dp, if (sel) Color(0xFFC4B5FD) else Color.White.copy(alpha = 0.14f)),
                                                    modifier = Modifier.height(23.dp)
                                                ) {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier.padding(horizontal = 8.dp)
                                                    ) {
                                                        Text(
                                                            text = label,
                                                            fontSize = 7.9.sp,
                                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                            color = Color.White,
                                                            fontFamily = TajawalFontFamily,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "شفافية مربع الصوت",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White.copy(alpha = 0.88f),
                                                fontFamily = TajawalFontFamily
                                            )
                                            Text(
                                                text = "${(voiceHudAlpha * 100).toInt()}%",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF34D399),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                        Slider(
                                            value = voiceHudAlpha,
                                            onValueChange = { v ->
                                                resetAutoHideTimer()
                                                val c = v.coerceIn(0.25f, 1.0f)
                                                voiceHudAlpha = c
                                                FullscreenHudPrefs.setVoiceAlpha(context, c, isPortrait = false)
                                            },
                                            valueRange = 0.25f..1.0f,
                                            modifier = Modifier.fillMaxWidth().height(20.dp),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFF34D399),
                                                activeTrackColor = Color(0xFF10B981),
                                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                                            )
                                        )

                                        Spacer(modifier = Modifier.height(3.dp))
                                        SharedDisplayEnhancementSliders(
                                            isDark = true,
                                            onInteract = resetAutoHideTimer
                                        )
                                        Spacer(modifier = Modifier.height(5.dp))
                                        Surface(
                                            onClick = {
                                                resetAutoHideTimer()
                                                showSettingsPopover = false
                                                showChatStyleSheet = true
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF7C3AED).copy(alpha = 0.72f),
                                            border = BorderStroke(0.8.dp, Color(0xFFC4B5FD).copy(alpha = 0.65f)),
                                            modifier = Modifier.fillMaxWidth().height(30.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(Icons.Default.TextFormat, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = "إعدادات الدردشة والخط والحركة",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    fontFamily = TajawalFontFamily
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 6x. Draggable Live Chat Typography & Behavior Studio Sheet (Landscape)
                    if (showChatStyleSheet) {
                        SharedLiveChatStyleSheet(
                            isLandscape = true,
                            onDismiss = { showChatStyleSheet = false }
                        )
                    }

                    // 6a. Sleek Top-Bar Search Dropdown Panel (YouTube, Movies/Cinema, M3U)
                    AnimatedVisibility(
                        visible = showTopBar && showSearchPanel && onSearchQueryChangeState.value != null,
                        enter = fadeIn(tween(150)) + slideInVertically(tween(150)) { -it / 4 },
                        exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 4 },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 46.dp, start = 14.dp, end = 14.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xEE0B1220),
                                border = BorderStroke(1.dp, Color(0xFF60A5FA).copy(alpha = 0.48f)),
                                shadowElevation = 14.dp,
                                modifier = Modifier
                                    .widthIn(min = 280.dp, max = 440.dp)
                                    .fillMaxWidth(0.68f)
                                    .heightIn(max = 264.dp)
                                    .pointerInput(Unit) { detectTapGestures { resetAutoHideTimer() } }
                            ) {
                                Column(
                                    modifier = Modifier.padding(9.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    // Search input row
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        // Keep full TextFieldValue locally so Arabic IME composition & cursor NEVER jump to index 0!
                                        var searchFieldValue by remember {
                                            mutableStateOf(
                                                TextFieldValue(
                                                    text = searchQueryState.value,
                                                    selection = TextRange(searchQueryState.value.length)
                                                )
                                            )
                                        }
                                        LaunchedEffect(searchQueryState.value) {
                                            if (searchQueryState.value != searchFieldValue.text) {
                                                searchFieldValue = TextFieldValue(
                                                    text = searchQueryState.value,
                                                    selection = TextRange(searchQueryState.value.length)
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (searchFieldValue.text.isEmpty()) {
                                                Text(
                                                    text = searchPlaceholderState.value,
                                                    fontSize = 11.sp,
                                                    color = Color.White.copy(alpha = 0.50f),
                                                    fontFamily = TajawalFontFamily,
                                                    maxLines = 1,
                                                    style = TextStyle(textDirection = TextDirection.Rtl)
                                                )
                                            }
                                            BasicTextField(
                                                value = searchFieldValue,
                                                onValueChange = { tfv ->
                                                    searchFieldValue = tfv
                                                    searchTypingNonce++
                                                    resetAutoHideTimer()
                                                    if (tfv.text != searchQueryState.value) {
                                                        onSearchQueryChangeState.value?.invoke(tfv.text)
                                                    }
                                                },
                                                singleLine = true,
                                                textStyle = TextStyle(
                                                    color = Color.White,
                                                    fontSize = 11.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    textDirection = TextDirection.ContentOrRtl,
                                                    textAlign = TextAlign.Start
                                                ),
                                                cursorBrush = SolidColor(Color(0xFF60A5FA)),
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                keyboardActions = KeyboardActions(
                                                    onSearch = {
                                                        resetAutoHideTimer()
                                                        onSearchSubmitState.value?.invoke(searchFieldValue.text)
                                                        dismissKeyboardNow()
                                                    }
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .onFocusChanged { fs ->
                                                        isSearchFocused = fs.isFocused
                                                        if (fs.isFocused) searchTypingNonce++
                                                    }
                                            )
                                        }
                                        if (searchQueryState.value.isNotEmpty()) {
                                            IconButton(
                                                onClick = {
                                                    resetAutoHideTimer()
                                                    onSearchQueryChangeState.value?.invoke("")
                                                },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(Icons.Default.Clear, contentDescription = "مسح", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        Surface(
                                            onClick = {
                                                resetAutoHideTimer()
                                                onSearchSubmitState.value?.invoke(searchQueryState.value)
                                                dismissKeyboardNow()
                                            },
                                            shape = CircleShape,
                                            color = Color(0xFF2563EB),
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.Search, contentDescription = "بحث", tint = Color.White, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                dismissKeyboardNow()
                                                showSearchPanel = false
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(16.dp))
                                        }
                                    }

                                    // Dropdown Results List
                                    val resultsNow = searchResultsState.value
                                    if (isSearchingState.value) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().height(84.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                color = Color(0xFF60A5FA),
                                                strokeWidth = 2.2.dp,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    } else if (resultsNow.isEmpty()) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().height(56.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = if (searchQueryState.value.isBlank()) "اكتب للبحث عن فيديو أو مقطع أو قناة" else "لا توجد نتائج مطابقة",
                                                fontSize = 10.sp,
                                                color = Color.White.copy(alpha = 0.65f),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxWidth().heightIn(max = 196.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            items(resultsNow, key = { it.id }) { item ->
                                                Surface(
                                                    onClick = {
                                                        resetAutoHideTimer()
                                                        dismissKeyboardNow()
                                                        showSearchPanel = false
                                                        onSelectSearchResultState.value?.invoke(item)
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (item.isCurrent) Color(0xFF1E3A8A).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.07f),
                                                    border = BorderStroke(
                                                        0.8.dp,
                                                        if (item.isCurrent) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.12f)
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(width = 62.dp, height = 38.dp)
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(Color.Black),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            if (item.thumbnailUrl.isNotBlank()) {
                                                                AsyncImage(
                                                                    model = item.thumbnailUrl,
                                                                    contentDescription = item.title,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier.fillMaxSize()
                                                                )
                                                            } else {
                                                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                                                            }
                                                            if (item.badge.isNotBlank()) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .align(Alignment.BottomEnd)
                                                                        .padding(2.dp)
                                                                        .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(4.dp))
                                                                        .padding(horizontal = 3.dp, vertical = 1.dp)
                                                                ) {
                                                                    Text(
                                                                        text = item.badge,
                                                                        fontSize = 6.8.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = Color.White,
                                                                        maxLines = 1
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                            Text(
                                                                text = item.title,
                                                                fontSize = 9.8.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = if (item.isCurrent) Color(0xFFBFDBFE) else Color.White,
                                                                fontFamily = TajawalFontFamily,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            if (item.subtitle.isNotBlank()) {
                                                                Text(
                                                                    text = item.subtitle,
                                                                    fontSize = 8.sp,
                                                                    color = Color.White.copy(alpha = 0.66f),
                                                                    fontFamily = TajawalFontFamily,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                            }
                                                        }
                                                        Icon(
                                                            imageVector = if (item.isCurrent) Icons.Default.Equalizer else Icons.Default.PlayCircleOutline,
                                                            contentDescription = null,
                                                            tint = if (item.isCurrent) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.72f),
                                                            modifier = Modifier.size(18.dp)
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

                    // 6b. Members Count & Permissions Popover (ALL rooms)
                    AnimatedVisibility(
                        visible = showTopBar && showMembersPopover,
                        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.94f),
                        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.94f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                top = 46.dp,
                                end = 12.dp
                            )
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            val members = roomUsersState.value
                            val canManage = canManageMembersState.value && onMemberActionState.value != null
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xEB0B1220),
                                border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.45f)),
                                shadowElevation = 12.dp,
                                modifier = Modifier
                                    .width(304.dp)
                                    .heightIn(max = 260.dp)
                                    .pointerInput(Unit) { detectTapGestures { resetAutoHideTimer() } }
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(Icons.Default.Group, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(16.dp))
                                            Text(
                                                text = "الأعضاء والصلاحيات (${members.size})",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                        IconButton(
                                            onClick = { showMembersPopover = false },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(14.dp))
                                        }
                                    }

                                    LazyColumn(
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 205.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        items(members, key = { it.id }) { member ->
                                            val isMe = member.id.equals(currentUserIdState.value, ignoreCase = true)
                                            val avatarModel = remember(member.id, member.name, member.avatarUrl) {
                                                CloudflareClient.resolveAvatarModel(context, member.avatarUrl, member.id, member.name)
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = Color.White.copy(alpha = if (isMe) 0.11f else 0.06f),
                                                border = BorderStroke(0.7.dp, if (member.isSpeaking) Color(0xFF3B82F6) else Color.White.copy(alpha = 0.12f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(24.dp)
                                                                .clip(CircleShape)
                                                                .background(member.avatarBg.copy(alpha = 0.85f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(
                                                                text = member.name.take(1).ifBlank { "ع" },
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = Color.White,
                                                                fontFamily = TajawalFontFamily
                                                            )
                                                            if (avatarModel.toString().isNotBlank()) {
                                                                AsyncImage(
                                                                    model = avatarModel,
                                                                    contentDescription = member.name,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier.fillMaxSize()
                                                                )
                                                            }
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = member.name + if (isMe) " (أنت)" else "",
                                                                fontSize = 9.8.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = Color.White,
                                                                fontFamily = TajawalFontFamily,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = member.role.ifBlank { if (member.isHost) "مضيف" else "عضو" } +
                                                                    if (member.canChangeVideo) " • تحكم" else "",
                                                                fontSize = 8.sp,
                                                                color = if (member.isHost) Color(0xFFFBBF24) else Color(0xFF93C5FD),
                                                                fontFamily = TajawalFontFamily,
                                                                maxLines = 1
                                                            )
                                                        }
                                                        if (member.hasCameraActive) {
                                                            Icon(Icons.Default.Videocam, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(13.dp))
                                                        }
                                                        if (member.isMutedVoice) {
                                                            Icon(Icons.Default.MicOff, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(13.dp))
                                                        } else if (member.isSpeaking) {
                                                            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(13.dp))
                                                        }
                                                    }

                                                    if (canManage && !isMe) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            val perms = listOf(
                                                                Triple(
                                                                    if (member.canChangeVideo) "منع" else "سماح",
                                                                    if (member.canChangeVideo) Color(0xFFB45309) else Color(0xFF047857),
                                                                    if (member.canChangeVideo) "RESTRICT_VIDEO" else "ALLOW_VIDEO"
                                                                ),
                                                                Triple(
                                                                    if (member.isMutedVoice) "فك الصوت" else "كتم صوت",
                                                                    if (member.isMutedVoice) Color(0xFF047857) else Color(0xFF991B1B),
                                                                    if (member.isMutedVoice) "UNMUTE_VOICE" else "MUTE_VOICE"
                                                                ),
                                                                Triple(
                                                                    if (member.role.contains("مشرف")) "إلغاء إشراف" else "مشرف",
                                                                    if (member.role.contains("مشرف")) Color(0xFF475569) else Color(0xFF1D4ED8),
                                                                    if (member.role.contains("مشرف")) "DEMOTE" else "SET_MODERATOR"
                                                                ),
                                                                Triple("طرد", Color(0xFFDC2626), "KICK")
                                                            )
                                                            perms.forEach { (label, bg, act) ->
                                                                Surface(
                                                                    onClick = {
                                                                        resetAutoHideTimer()
                                                                        onMemberActionState.value?.invoke(member, act)
                                                                    },
                                                                    shape = RoundedCornerShape(7.dp),
                                                                    color = bg.copy(alpha = 0.85f),
                                                                    modifier = Modifier.weight(1f).height(22.dp)
                                                                ) {
                                                                    Box(contentAlignment = Alignment.Center) {
                                                                        Text(
                                                                            text = label,
                                                                            fontSize = 7.6.sp,
                                                                            fontWeight = FontWeight.Bold,
                                                                            color = Color.White,
                                                                            fontFamily = TajawalFontFamily,
                                                                            maxLines = 1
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
                                }
                            }
                        }
                    }

                    // 6c. Games-ONLY Control Popover (Player assignment P1/P2 + FPS/Frames + Processing + Speed)
                    AnimatedVisibility(
                        visible = showTopBar && showGamesPopover && gamesPanelContentState.value != null,
                        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.94f),
                        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.94f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 46.dp, end = 12.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color(0xEB0B1220),
                                border = BorderStroke(1.dp, Color(0xFF8B5CF6).copy(alpha = 0.50f)),
                                shadowElevation = 12.dp,
                                modifier = Modifier
                                    .width(310.dp)
                                    .heightIn(max = 268.dp)
                                    .pointerInput(Unit) { detectTapGestures { resetAutoHideTimer() } }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFFA78BFA), modifier = Modifier.size(16.dp))
                                            Text(
                                                text = "اللاعبين والفريمات والمعالجة",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                        IconButton(
                                            onClick = { showGamesPopover = false },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(14.dp))
                                        }
                                    }
                                    gamesPanelContentState.value?.invoke(this, resetAutoHideTimer)
                                }
                            }
                        }
                    }

                    // 7. Freely Draggable Floating Message Composer Box (toggled from top bar)
                    if (showFloatingComposer && onSendMessageState.value != null) {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(composerOffsetX.roundToInt(), composerOffsetY.roundToInt()) }
                                .onSizeChanged { s ->
                                    composerWidthPx = s.width
                                    composerHeightPx = s.height
                                    if (rootWidthPx > 0 && rootHeightPx > 0) {
                                        composerOffsetX = composerOffsetX.coerceIn(0f, (rootWidthPx - s.width).coerceAtLeast(0).toFloat())
                                        composerOffsetY = composerOffsetY.coerceIn(0f, (rootHeightPx - s.height).coerceAtLeast(0).toFloat())
                                    }
                                }
                                .pointerInput(hostToken) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val maxX = (rootWidthPx - composerWidthPx).coerceAtLeast(0).toFloat()
                                        val maxY = (rootHeightPx - composerHeightPx).coerceAtLeast(0).toFloat()
                                        composerOffsetX = (composerOffsetX + dragAmount.x).coerceIn(0f, maxX)
                                        composerOffsetY = (composerOffsetY + dragAmount.y).coerceIn(0f, maxY)
                                    }
                                }
                                .imePadding()
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color(0xDC0B1220),
                                    border = BorderStroke(1.dp, Color(0xFF60A5FA).copy(alpha = 0.50f)),
                                    shadowElevation = 10.dp,
                                    modifier = Modifier.width(268.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DragIndicator,
                                            contentDescription = "تحريك",
                                            tint = Color.White.copy(alpha = 0.55f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(alpha = 0.10f))
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (composerFieldValue.text.isEmpty()) {
                                                Text(
                                                    text = "اكتب رسالة...",
                                                    fontSize = 11.sp,
                                                    color = Color.White.copy(alpha = 0.48f),
                                                    fontFamily = TajawalFontFamily,
                                                    maxLines = 1,
                                                    style = TextStyle(textDirection = TextDirection.Rtl)
                                                )
                                            }
                                            BasicTextField(
                                                value = composerFieldValue,
                                                onValueChange = { tfv ->
                                                    composerFieldValue = tfv
                                                    composerTypingNonce++
                                                },
                                                singleLine = true,
                                                textStyle = TextStyle(
                                                    color = Color.White,
                                                    fontSize = 11.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    textDirection = TextDirection.ContentOrRtl,
                                                    textAlign = TextAlign.Start
                                                ),
                                                cursorBrush = SolidColor(Color(0xFF60A5FA)),
                                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                                keyboardActions = KeyboardActions(
                                                    onSend = {
                                                        val trimmed = composerFieldValue.text.trim()
                                                        if (trimmed.isNotEmpty()) {
                                                            onSendMessageState.value?.invoke(trimmed)
                                                            composerFieldValue = TextFieldValue("")
                                                        }
                                                        dismissKeyboardNow()
                                                    }
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .onFocusChanged { fs ->
                                                        isComposerFocused = fs.isFocused
                                                        if (fs.isFocused) composerTypingNonce++
                                                    }
                                            )
                                        }
                                        Surface(
                                            onClick = {
                                                val trimmed = composerFieldValue.text.trim()
                                                if (trimmed.isNotEmpty()) {
                                                    onSendMessageState.value?.invoke(trimmed)
                                                    composerFieldValue = TextFieldValue("")
                                                }
                                                dismissKeyboardNow()
                                            },
                                            shape = CircleShape,
                                            color = if (composerFieldValue.text.isNotBlank()) Color(0xFF2563EB) else Color.White.copy(alpha = 0.16f),
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.Send,
                                                    contentDescription = "إرسال",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "إخفاء",
                                            tint = Color.White.copy(alpha = 0.65f),
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable {
                                                    dismissKeyboardNow()
                                                    showFloatingComposer = false
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 8. Sleek Translucent Bottom Seek Bar + Attached Live Thumbnail Preview Bubble (auto-hides after 3s)
                    val isSeekBarAvailable = showSeekBarPref && canSeekState.value && !isLiveStreamState.value &&
                        onSeekToState.value != null && durationSecState.value > 1.5f
                    AnimatedVisibility(
                        visible = isSeekBarAvailable && showBottomSeekBar,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                        exit = fadeOut(tween(240)) + slideOutVertically(tween(240)) { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        val safeDur = durationSecState.value.coerceAtLeast(1f)
                        val dispPos = (if (isScrubbingBottomSeek) bottomSeekScrubSec else positionSecState.value).coerceIn(0f, safeDur)
                        val progressFrac = (dispPos / safeDur).coerceIn(0f, 1f)
                        val thumbPreviewWidth = 108.dp
                        val thumbPreviewHeight = 66.dp

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Attached live preview thumbnail bubble directly above the thumb while scrubbing
                            if (isScrubbingBottomSeek) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 2.dp)
                                ) {
                                    val trackWPx = seekTrackWidthPx.coerceAtLeast(1)
                                    val bubbleWPx = with(density) { thumbPreviewWidth.toPx() }
                                    val sideOffsetPx = with(density) { 58.dp.toPx() }
                                    val rawCenterX = sideOffsetPx + (progressFrac * (trackWPx - 2f * sideOffsetPx).coerceAtLeast(1f))
                                    val clampedLeftPx = (rawCenterX - bubbleWPx / 2f)
                                        .coerceIn(0f, (trackWPx - bubbleWPx).coerceAtLeast(0f))
                                    val fallbackThumbUrl = previewThumbnailUrlProviderState.value?.invoke(dispPos).orEmpty()

                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.offset { IntOffset(clampedLeftPx.roundToInt(), 0) }
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xE60B1220),
                                            border = BorderStroke(1.2.dp, Color(0xFF60A5FA).copy(alpha = 0.85f)),
                                            shadowElevation = 10.dp,
                                            modifier = Modifier.size(width = thumbPreviewWidth, height = thumbPreviewHeight)
                                        ) {
                                            Box(modifier = Modifier.fillMaxSize()) {
                                                val bmp = seekPreviewBitmap
                                                if (bmp != null && !bmp.isRecycled) {
                                                    Image(
                                                        bitmap = bmp.asImageBitmap(),
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else if (fallbackThumbUrl.isNotBlank()) {
                                                    AsyncImage(
                                                        model = fallbackThumbUrl,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(Color(0xFF0F172A)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Movie,
                                                            contentDescription = null,
                                                            tint = Color(0xFF60A5FA).copy(alpha = 0.7f),
                                                            modifier = Modifier.size(22.dp)
                                                        )
                                                    }
                                                }

                                                Surface(
                                                    shape = RoundedCornerShape(50),
                                                    color = Color(0xC8000000),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomCenter)
                                                        .padding(bottom = 3.dp)
                                                ) {
                                                    Text(
                                                        text = formatFullscreenTime(dispPos),
                                                        fontSize = 8.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color.White,
                                                        fontFamily = TajawalFontFamily,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = Color(0xFF60A5FA),
                                            modifier = Modifier.size(16.dp).offset(y = (-5).dp)
                                        )
                                    }
                                }
                            }

                            // Slim translucent seek strip at bottom edge
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0x780B1220),
                                    border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                        .onSizeChanged { seekTrackWidthPx = it.width }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                resetSeekAutoHideTimer()
                                                onSeekToState.value?.invoke((dispPos - 10f).coerceIn(0f, safeDur))
                                            },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Replay10,
                                                contentDescription = "تأخير 10 ثوانٍ",
                                                tint = Color.White.copy(alpha = 0.90f),
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }

                                        Text(
                                            text = formatFullscreenTime(dispPos),
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF93C5FD),
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1
                                        )

                                        Slider(
                                            value = dispPos,
                                            onValueChange = { v ->
                                                isScrubbingBottomSeek = true
                                                bottomSeekScrubSec = v.coerceIn(0f, safeDur)
                                                resetSeekAutoHideTimer()
                                            },
                                            onValueChangeFinished = {
                                                val target = bottomSeekScrubSec.coerceIn(0f, safeDur)
                                                isScrubbingBottomSeek = false
                                                resetSeekAutoHideTimer()
                                                onSeekToState.value?.invoke(target)
                                            },
                                            valueRange = 0f..safeDur,
                                            modifier = Modifier.weight(1f).height(20.dp),
                                            colors = SliderDefaults.colors(
                                                thumbColor = Color(0xFF60A5FA),
                                                activeTrackColor = Color(0xFF3B82F6),
                                                inactiveTrackColor = Color.White.copy(alpha = 0.24f)
                                            )
                                        )

                                        Text(
                                            text = formatFullscreenTime(safeDur),
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White.copy(alpha = 0.78f),
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1
                                        )

                                        IconButton(
                                            onClick = {
                                                resetSeekAutoHideTimer()
                                                onSeekToState.value?.invoke((dispPos + 10f).coerceIn(0f, safeDur))
                                            },
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Forward10,
                                                contentDescription = "تقديم 10 ثوانٍ",
                                                tint = Color.White.copy(alpha = 0.90f),
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            } // end else (landscape fullscreen)
        }
        onDispose {
            if (FullscreenOverlayHost.ownerToken === hostToken) {
                FullscreenOverlayHost.ownerToken = null
                FullscreenOverlayHost.onBackPressed = null
                FullscreenOverlayHost.content = null
            }
        }
    }
}


internal fun formatVideoQualityLabel(heightPx: Int): String {
    return when {
        heightPx <= 0 -> "تلقائي"
        heightPx >= 2160 -> "4K"
        heightPx >= 1440 -> "2K"
        heightPx >= 1080 -> "1080p HD"
        heightPx >= 720 -> "720p HD"
        else -> "${heightPx}p"
    }
}

@Composable
internal fun SharedQualitySelectorRow(
    availableQualities: List<Int>,
    selectedQuality: Int,
    onSelectQuality: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val ordered = remember(availableQualities) {
        buildList {
            add(0)
            availableQualities.filter { it > 0 }.distinct().sortedDescending().forEach { add(it) }
        }
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.HighQuality,
                contentDescription = null,
                tint = Color(0xFF93C5FD),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "جودة العرض:",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.90f),
                fontFamily = TajawalFontFamily
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = formatVideoQualityLabel(selectedQuality),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF60A5FA),
                fontFamily = TajawalFontFamily
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            items(ordered, key = { "quality_opt_$it" }) { h ->
                val isSelected = selectedQuality == h
                Surface(
                    onClick = { onSelectQuality(h) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (isSelected) Color(0xFF2563EB).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.08f),
                    border = BorderStroke(
                        0.9.dp,
                        if (isSelected) Color(0xFF93C5FD) else Color.White.copy(alpha = 0.16f)
                    )
                ) {
                    Text(
                        text = formatVideoQualityLabel(h),
                        fontSize = 9.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = Color.White,
                        fontFamily = TajawalFontFamily,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

/**
 * Smooth vertical drag gesture overlay for ALL rooms & fullscreen orientations:
 * - Physical RIGHT side drag up/down: Volume (0–100%, via room callback or system AudioManager fallback)
 * - Physical LEFT side drag up/down: Screen brightness (15–100%, via DisplayEnhancementPrefs)
 * - Optional double-tap left/right thirds: skip -10s / +10s with animated ripple pill
 */
@Composable
internal fun FullscreenEdgeGestureOverlay(
    mediaVolume: Float,
    onMediaVolumeChange: ((Float) -> Unit)?,
    enabled: Boolean = true,
    edgeOnly: Boolean = false,
    canDoubleTapSeek: Boolean = false,
    currentPositionSec: Float = 0f,
    durationSec: Float = 0f,
    onSeekTo: ((Float) -> Unit)? = null,
    onDoubleTapCenter: ((xFrac: Float, yFrac: Float) -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val mediaVolumeState = rememberUpdatedState(mediaVolume)
    val onMediaVolumeChangeState = rememberUpdatedState(onMediaVolumeChange)
    val enabledState = rememberUpdatedState(enabled)
    val edgeOnlyState = rememberUpdatedState(edgeOnly)
    val canDoubleTapSeekState = rememberUpdatedState(canDoubleTapSeek)
    val currentPosState = rememberUpdatedState(currentPositionSec)
    val durationState = rememberUpdatedState(durationSec)
    val onSeekToState = rememberUpdatedState(onSeekTo)
    val onDoubleTapCenterState = rememberUpdatedState(onDoubleTapCenter)
    val onLongPressState = rememberUpdatedState(onLongPress)

    var overlayKind by remember { mutableStateOf<String?>(null) } // "VOLUME" | "BRIGHTNESS"
    var overlayValue by remember { mutableFloatStateOf(0.5f) }
    var dismissNonce by remember { mutableIntStateOf(0) }
    var isDraggingNow by remember { mutableStateOf(false) }

    var skipFeedbackDir by remember { mutableStateOf<Int?>(null) } // -1 or +1
    var skipFeedbackNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(dismissNonce, isDraggingNow, overlayKind) {
        if (overlayKind != null && !isDraggingNow) {
            delay(850L)
            overlayKind = null
        }
    }

    LaunchedEffect(skipFeedbackNonce, skipFeedbackDir) {
        if (skipFeedbackDir != null) {
            delay(650L)
            skipFeedbackDir = null
        }
    }

    fun readCurrentVolumeFraction(): Float {
        return if (onMediaVolumeChangeState.value != null) {
            mediaVolumeState.value.coerceIn(0f, 1f)
        } else {
            val am = audioManager ?: return mediaVolumeState.value.coerceIn(0f, 1f)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
            cur.toFloat() / max.toFloat()
        }
    }

    fun applyVolumeFraction(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        val cb = onMediaVolumeChangeState.value
        if (cb != null) {
            cb(clamped)
        } else {
            audioManager?.let { am ->
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = (clamped * max).roundToInt().coerceIn(0, max)
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
            }
        }
    }

    fun readCurrentBrightnessFraction(): Float {
        val stored = DisplayEnhancementPrefs.brightnessState
        if (stored >= 0f) return stored.coerceIn(0.15f, 1f)
        val winVal = findHostActivityForFullscreen(context)?.window?.attributes?.screenBrightness ?: -1f
        return if (winVal in 0.15f..1f) winVal else 0.55f
    }

    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapSide by remember { mutableIntStateOf(0) } // -1 left, 0 center, +1 right

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = modifier
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        if (!enabledState.value) return@awaitEachGesture
                        val widthPx = size.width.toFloat().coerceAtLeast(1f)
                        val heightPx = size.height.toFloat().coerceAtLeast(1f)
                        val x = down.position.x
                        val y = down.position.y
                        val isInLeftStrip = if (edgeOnlyState.value) x < widthPx * 0.22f else x < widthPx * 0.5f
                        val isInRightStrip = if (edgeOnlyState.value) x > widthPx * 0.78f else x >= widthPx * 0.5f
                        if (!isInLeftStrip && !isInRightStrip) return@awaitEachGesture

                        val touchSlop = viewConfig.touchSlop * 1.15f
                        val dragRangePx = (heightPx * 0.62f).coerceAtLeast(180f)
                        val downAtMs = System.currentTimeMillis()
                        val lpTimeoutMs = viewConfig.longPressTimeoutMillis.coerceIn(380L, 680L)
                        var totalDx = 0f
                        var totalDy = 0f
                        var activeDrag = false
                        var longPressFired = false
                        var startVal = 0f
                        var draggedKind = if (isInRightStrip) "VOLUME" else "BRIGHTNESS"
                        var lastEventUp = false

                        while (true) {
                            val canWaitLongPress = !activeDrag && !longPressFired &&
                                onLongPressState.value != null && !edgeOnlyState.value &&
                                abs(totalDx) < touchSlop && abs(totalDy) < touchSlop
                            val event = if (canWaitLongPress) {
                                val remainMs = (lpTimeoutMs - (System.currentTimeMillis() - downAtMs)).coerceAtLeast(1L)
                                val nextEv = withTimeoutOrNull(remainMs) { awaitPointerEvent() }
                                if (nextEv == null) {
                                    longPressFired = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPressState.value?.invoke()
                                    continue
                                }
                                nextEv
                            } else {
                                awaitPointerEvent()
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (longPressFired) change.consume()
                                lastEventUp = true
                                break
                            }
                            if (longPressFired) {
                                change.consume()
                                continue
                            }
                            if (change.isConsumed && !activeDrag) break
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (!activeDrag) {
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx) * 1.35f) {
                                    activeDrag = true
                                    isDraggingNow = true
                                    draggedKind = if (isInRightStrip) "VOLUME" else "BRIGHTNESS"
                                    startVal = if (draggedKind == "VOLUME") {
                                        readCurrentVolumeFraction()
                                    } else {
                                        readCurrentBrightnessFraction()
                                    }
                                    overlayKind = draggedKind
                                    overlayValue = startVal
                                    change.consume()
                                } else if (abs(totalDx) > touchSlop * 1.4f && abs(totalDx) > abs(totalDy)) {
                                    break
                                }
                            } else {
                                change.consume()
                                val fracDelta = -totalDy / dragRangePx
                                if (draggedKind == "VOLUME") {
                                    val nextVol = (startVal + fracDelta).coerceIn(0f, 1f)
                                    overlayValue = nextVol
                                    applyVolumeFraction(nextVol)
                                } else {
                                    val nextBri = (startVal + fracDelta).coerceIn(0.15f, 1f)
                                    overlayValue = nextBri
                                    DisplayEnhancementPrefs.setBrightness(context, nextBri)
                                }
                            }
                        }

                        if (activeDrag) {
                            isDraggingNow = false
                            dismissNonce++
                        } else if (!longPressFired && lastEventUp && abs(totalDx) < touchSlop && abs(totalDy) < touchSlop) {
                            val canSeekNow = canDoubleTapSeekState.value && onSeekToState.value != null && durationState.value > 1.5f
                            val tapSide = when {
                                canSeekNow && x < widthPx * 0.34f -> -1
                                canSeekNow && x > widthPx * 0.66f -> 1
                                else -> 0
                            }
                            val now = System.currentTimeMillis()
                            if (tapSide == lastTapSide && (now - lastTapTimeMs) in 40L..320L) {
                                if (tapSide != 0 && canSeekNow) {
                                    val deltaSec = if (tapSide > 0) 10f else -10f
                                    val targetSec = (currentPosState.value + deltaSec).coerceIn(0f, durationState.value)
                                    onSeekToState.value?.invoke(targetSec)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    skipFeedbackDir = tapSide
                                    skipFeedbackNonce++
                                } else if (onDoubleTapCenterState.value != null) {
                                    onDoubleTapCenterState.value?.invoke(
                                        (x / widthPx).coerceIn(0.08f, 0.92f),
                                        (y / heightPx).coerceIn(0.18f, 0.88f)
                                    )
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastTapTimeMs = 0L
                                lastTapSide = 0
                            } else {
                                lastTapTimeMs = now
                                lastTapSide = tapSide
                            }
                        }
                    }
                }
        ) {
            // Sleek animated glass Volume / Brightness HUD pill
            AnimatedVisibility(
                visible = overlayKind != null,
                enter = fadeIn(tween(120)) + scaleIn(tween(120), initialScale = 0.92f),
                exit = fadeOut(tween(220)),
                modifier = Modifier
                    .align(if (overlayKind == "VOLUME") Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 24.dp)
            ) {
                val isVolume = overlayKind == "VOLUME"
                val pct = (overlayValue * 100f).roundToInt().coerceIn(0, 100)
                val accentColor = if (isVolume) Color(0xFF60A5FA) else Color(0xFFFBBF24)
                val iconVec = if (isVolume) {
                    when {
                        pct <= 0 -> Icons.Default.VolumeOff
                        pct < 50 -> Icons.Default.VolumeDown
                        else -> Icons.Default.VolumeUp
                    }
                } else {
                    when {
                        pct < 35 -> Icons.Default.BrightnessLow
                        pct < 70 -> Icons.Default.BrightnessMedium
                        else -> Icons.Default.BrightnessHigh
                    }
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xCC090F1E),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    shadowElevation = 14.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = iconVec,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Box(
                            modifier = Modifier
                                .width(6.dp)
                                .height(112.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.20f))
                        ) {
                            val barFill = if (isVolume) {
                                overlayValue.coerceIn(0f, 1f)
                            } else {
                                ((overlayValue - 0.15f) / 0.85f).coerceIn(0f, 1f)
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .fillMaxHeight(barFill)
                                    .clip(RoundedCornerShape(50))
                                    .background(accentColor)
                            )
                        }
                        Text(
                            text = "$pct%",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = TajawalFontFamily
                        )
                    }
                }
            }

            // Double-tap -10s / +10s ripple feedback pill
            AnimatedVisibility(
                visible = skipFeedbackDir != null,
                enter = fadeIn(tween(110)) + scaleIn(tween(110), initialScale = 0.86f),
                exit = fadeOut(tween(240)),
                modifier = Modifier
                    .align(if ((skipFeedbackDir ?: 1) > 0) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 36.dp)
            ) {
                val isForward = (skipFeedbackDir ?: 1) > 0
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xBB090F1E),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                            contentDescription = null,
                            tint = Color(0xFF93C5FD),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (isForward) "+10 ث" else "-10 ث",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = TajawalFontFamily
                        )
                    }
                }
            }
        }
    }
}

internal data class RoomHeartParticle(
    val id: Long,
    val startXFrac: Float,
    val startYFrac: Float,
    val color: Color,
    val sizeDp: Float,
    val driftSign: Float
)

internal fun formatHeartCount(count: Int): String {
    return when {
        count >= 1_000_000 -> String.format("%.1fM", count / 1_000_000f)
        count >= 1_000 -> String.format("%.1fK", count / 1_000f)
        else -> count.toString()
    }
}

@Composable
internal fun FloatingHeartsOverlay(
    particles: List<RoomHeartParticle>,
    onParticleFinished: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier = modifier) {
            val maxW = maxWidth
            val maxH = maxHeight
            particles.forEach { p ->
                key("heart_p_${p.id}") {
                    val progress = remember { Animatable(0f) }
                    LaunchedEffect(p.id) {
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 1450, easing = FastOutSlowInEasing)
                        )
                        onParticleFinished(p.id)
                    }
                    val t = progress.value
                    val scale = when {
                        t < 0.16f -> 0.35f + (t / 0.16f) * 0.90f
                        t < 0.30f -> 1.25f - ((t - 0.16f) / 0.14f) * 0.25f
                        else -> 1.0f - (t - 0.30f) * 0.22f
                    }
                    val alpha = if (t < 0.65f) 1f else ((1f - t) / 0.35f).coerceIn(0f, 1f)
                    val swayDp = (sin(t * 9.0) * 18.0 * p.driftSign).toFloat().dp
                    val riseDp = (t * 230f).dp
                    val baseX = maxW * p.startXFrac
                    val baseY = maxH * p.startYFrac

                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = null,
                        tint = p.color.copy(alpha = alpha),
                        modifier = Modifier
                            .offset(
                                x = baseX + swayDp - (p.sizeDp / 2f).dp,
                                y = baseY - riseDp - (p.sizeDp / 2f).dp
                            )
                            .size(p.sizeDp.dp)
                            .scale(scale)
                            .graphicsLayer {
                                rotationZ = (sin(t * 6.0) * 14.0 * p.driftSign).toFloat()
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun FramelessTopIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color = Color.White,
    size: Dp = 32.dp,
    iconSize: Dp = 20.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .size(iconSize + 1.dp)
                .offset(x = 0.dp, y = 1.dp)
        )
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun PortraitLiveChatBubble(
    senderName: String,
    senderAvatarModel: Any?,
    avatarColor: Color,
    text: String,
    isTypingPreview: Boolean = false,
    modifier: Modifier = Modifier
) {
    val hasAvatar = senderAvatarModel != null && senderAvatarModel.toString().isNotBlank()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isTypingPreview) Color(0xB81E3A8A) else Color(0x9408101E),
        border = BorderStroke(
            width = if (isTypingPreview) 0.9.dp else 0.55.dp,
            color = if (isTypingPreview) Color(0xFF93C5FD).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.14f)
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(avatarColor.copy(alpha = 0.85f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = senderName.ifBlank { "ع" }.take(1).uppercase(),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    fontFamily = TajawalFontFamily
                )
                if (hasAvatar) {
                    AsyncImage(
                        model = senderAvatarModel,
                        contentDescription = senderName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isTypingPreview) "$senderName (يكتب الآن...)" else senderName,
                        fontSize = 9.8.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isTypingPreview) Color(0xFFBFDBFE) else Color(0xFF93C5FD),
                        fontFamily = TajawalFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = text,
                    fontSize = 11.sp,
                    lineHeight = 14.5.sp,
                    color = Color.White.copy(alpha = 0.96f),
                    fontFamily = TajawalFontFamily,
                    style = TextStyle(
                        textDirection = TextDirection.ContentOrRtl,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            offset = Offset(0f, 1f),
                            blurRadius = 3f
                        )
                    )
                )
            }
        }
    }
}

/**
 * TikTok / Bigo-style Vertical Fullscreen Live-Broadcast Mode.
 * Triggered directly from the Landscape Fullscreen top bar without restarting playback, Agora cameras, or Socket.IO.
 * Features:
 * - Frameless/borderless top action icons & clean room name (NO red "مباشر" badge!)
 * - Auto-hides top bar controls after 5s leaving only ONE tiny Tune trigger button below the center camera cutout
 *   (Close & Viewer count remain gently visible at corners)
 * - Video starts flush at top = 0.dp behind the translucent top bar overlay
 * - Live on-screen typing preview + avatar chat bubbles (photo + name + text) across ALL portrait layouts
 * - Smooth imePadding() keyboard resize so users see both what they type and the live video above it
 * - Edge vertical drag gestures: RIGHT = Volume, LEFT = Brightness (+ double-tap -10s/+10s seek)
 * - Dynamic video quality selector + Games Room controller button/settings & touch gamepad deck
 */
@Composable
internal fun SharedPortraitLiveBroadcastContent(
    roomUsers: List<YouTubeRoomUser>,
    chatMessages: List<YouTubeChatMessage>,
    currentUserId: String,
    roomTitle: String,
    hostNameOverride: String,
    isLocalTalking: Boolean,
    isLocalCameraActive: Boolean,
    isFillScreen: Boolean,
    portraitLayoutMode: Int,
    onPortraitLayoutChange: (Int) -> Unit,
    selectedHeroUserId: String?,
    onSelectHeroUserId: (String?) -> Unit,
    cameraSizeMode: Int,
    onCameraSizeChange: (Int) -> Unit,
    cameraLayoutMode: Int,
    onCameraLayoutChange: (Int) -> Unit,
    cameraHudAlpha: Float,
    onCameraAlphaChange: (Float) -> Unit,
    showSeekBarPref: Boolean,
    onToggleSeekBarPref: () -> Unit,
    onToggleFillScreen: () -> Unit,
    onRotateToLandscape: () -> Unit,
    onExitFullscreen: () -> Unit,
    mediaContent: @Composable BoxScope.() -> Unit,
    mediaVolume: Float,
    isMediaMuted: Boolean,
    onMediaVolumeChange: ((Float) -> Unit)?,
    onToggleMediaMute: (() -> Unit)?,
    onToggleMic: (() -> Unit)?,
    onToggleCamera: (() -> Unit)?,
    onSwitchOwnCamera: (() -> Unit)?,
    onSendMessage: ((String) -> Unit)?,
    canSeek: Boolean,
    isLiveStream: Boolean,
    positionSec: Float,
    durationSec: Float,
    onSeekTo: ((Float) -> Unit)?,
    previewThumbnailUrlProvider: ((Float) -> String)?,
    onGrabPreviewBitmap: (suspend (Float) -> Bitmap?)?,
    canManageMembers: Boolean,
    onMemberAction: ((YouTubeRoomUser, String) -> Unit)?,
    availableQualities: List<Int> = emptyList(),
    selectedQuality: Int = 0,
    onSelectQuality: ((Int) -> Unit)? = null,
    gamesPanelContent: (@Composable ColumnScope.(onInteract: () -> Unit) -> Unit)? = null,
    persistentOverlay: (@Composable BoxScope.() -> Unit)? = null,
    interceptMediaTaps: Boolean = true,
    heartCount: Int = 0,
    heartParticles: List<RoomHeartParticle> = emptyList(),
    onEmitHeart: (xFrac: Float, yFrac: Float, burst: Int) -> Unit = { _, _, _ -> },
    onRemoveHeartParticle: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val zegoStreamRev = ZegoCallManager.watchPartyStreamRevision

    val topCutoutDp = maxOf(
        WindowInsets.displayCutout.asPaddingValues().calculateTopPadding(),
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
        24.dp
    )

    var showPortraitTopBar by remember { mutableStateOf(true) }
    var topBarHideNonce by remember { mutableIntStateOf(0) }
    var showLayoutStrip by remember { mutableStateOf(false) }
    var showPortraitSettings by remember { mutableStateOf(false) }
    var showPortraitMembers by remember { mutableStateOf(false) }
    var showPortraitGames by remember { mutableStateOf(false) }
    var composerFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var isComposerFocused by remember { mutableStateOf(false) }
    var isScrubbingSeek by remember { mutableStateOf(false) }
    var scrubSec by remember { mutableFloatStateOf(0f) }
    var seekPreviewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var seekTrackW by remember { mutableIntStateOf(0) }

    fun openPortraitTopBarBriefly() {
        showPortraitTopBar = true
        topBarHideNonce++
    }

    LaunchedEffect(showPortraitTopBar, topBarHideNonce, showPortraitSettings, showPortraitMembers, showPortraitGames) {
        if (showPortraitTopBar && !showPortraitSettings && !showPortraitMembers && !showPortraitGames) {
            delay(5000L)
            showPortraitTopBar = false
            showLayoutStrip = false
        }
    }

    // Draggable Video PiP offsets inside HERO_HOST_PIP layout
    var rootW by remember { mutableIntStateOf(0) }
    var rootH by remember { mutableIntStateOf(0) }
    var pipOffsetX by remember { mutableFloatStateOf(0f) }
    var pipOffsetY by remember { mutableFloatStateOf(0f) }
    var pipWidthPx by remember { mutableIntStateOf(0) }
    var pipHeightPx by remember { mutableIntStateOf(0) }
    var hasInitPipPos by remember { mutableStateOf(false) }

    val locallyMutedPeers = remember { mutableStateMapOf<String, Boolean>() }
    val activeCameraUsers = remember(roomUsers, isLocalCameraActive, currentUserId, zegoStreamRev) {
        roomUsers.filter { u ->
            val isMe = u.id.equals(currentUserId, ignoreCase = true)
            if (isMe) isLocalCameraActive
            else (u.hasCameraActive || ZegoCallManager.isWatchPartyRemoteCameraOpen(u.id))
        }.take(8)
    }

    val hostUser = remember(roomUsers, hostNameOverride) {
        detectRoomHostUser(roomUsers, hostNameOverride)
    }
    val meUser = remember(roomUsers, currentUserId) {
        roomUsers.firstOrNull { it.id.equals(currentUserId, ignoreCase = true) }
    }
    val displayHostName = hostNameOverride.ifBlank { hostUser?.name.orEmpty() }
    val displayRoomTitle = roomTitle.ifBlank { displayHostName }.ifBlank { "الغرفة" }

    val heroCamUser = remember(activeCameraUsers, selectedHeroUserId, hostUser) {
        selectedHeroUserId?.let { sid -> activeCameraUsers.firstOrNull { it.id == sid } }
            ?: hostUser?.let { h -> activeCameraUsers.firstOrNull { it.id == h.id } }
            ?: activeCameraUsers.firstOrNull()
    }
    val otherCamUsers = remember(activeCameraUsers, heroCamUser) {
        if (heroCamUser == null) emptyList() else activeCameraUsers.filter { it.id != heroCamUser.id }
    }

    val previewStepSec = when {
        durationSec > 600f -> 6
        durationSec > 180f -> 4
        durationSec > 60f -> 2
        else -> 1
    }
    val targetPreviewBucket = ((scrubSec.toInt().coerceAtLeast(0)) / previewStepSec) * previewStepSec
    LaunchedEffect(isScrubbingSeek, targetPreviewBucket) {
        if (!isScrubbingSeek) {
            seekPreviewBmp = null
            return@LaunchedEffect
        }
        // Instant <1ms nearest cached frame on frame 0 so scrubbing feels immediate!
        SeekPreviewFrameEngine.findNearestCachedFrameForActiveStream(scrubSec)?.let { cached ->
            if (!cached.isRecycled) seekPreviewBmp = cached
        }
        val grabber = onGrabPreviewBitmap
        if (grabber != null) {
            try {
                val bmp = grabber(targetPreviewBucket.toFloat())
                if (isActive && bmp != null && !bmp.isRecycled) {
                    seekPreviewBmp = bmp
                }
            } catch (_: Throwable) {
                // retain nearest/previous frame safely
            }
        }
    }

    val portraitLayouts = remember {
        listOf(
            FullscreenHudPrefs.PORTRAIT_LAYOUT_SPLIT to "مقسوم",
            FullscreenHudPrefs.PORTRAIT_LAYOUT_HERO_HOST_PIP to "المضيف طولي",
            FullscreenHudPrefs.PORTRAIT_LAYOUT_DUAL_VERTICAL to "ثنائي عمودي",
            FullscreenHudPrefs.PORTRAIT_LAYOUT_LIVE_CHAT to "بث وتعليقات",
            FullscreenHudPrefs.PORTRAIT_LAYOUT_GROUP_GRID to "شبكة جماعية",
            FullscreenHudPrefs.PORTRAIT_LAYOUT_CINEMA_STAGE to "مسرح الكاميرا"
        )
    }

    @Composable
    fun PortraitCamCard(
        user: YouTubeRoomUser,
        isHero: Boolean,
        compact: Boolean = false,
        cornerRadius: Dp = 12.dp,
        modifier: Modifier = Modifier
    ) {
        val isMe = user.id.equals(currentUserId, ignoreCase = true)
        val isMutedPeer = !isMe && (locallyMutedPeers[user.id] == true)
        val isMicActive = if (isMe) isLocalTalking else (!user.isMutedVoice && !isMutedPeer)
        val isSpeaking = if (isMe) (isLocalTalking && !user.isMutedVoice) else (user.isSpeaking && !user.isMutedVoice && !isMutedPeer)
        key("portrait_cam_${user.id}_${portraitLayoutMode}_${if (isHero) "hero" else "sub"}") {
            FlushLiveCameraTile(
                camUser = user,
                isMe = isMe,
                isMicActive = isMicActive,
                isSpeakingNow = isSpeaking,
                isSpotlight = isHero,
                isPinnedHero = selectedHeroUserId == user.id || (selectedHeroUserId == null && hostUser?.id == user.id),
                compactMode = compact,
                onToggleMic = {
                    if (isMe) onToggleMic?.invoke()
                    else {
                        val next = !isMutedPeer
                        locallyMutedPeers[user.id] = next
                        ZegoCallManager.setRemoteUserAudioMuted(user.id, next)
                    }
                },
                onSwitchOwnCamera = if (isMe) onSwitchOwnCamera else null,
                cornerRadius = cornerRadius,
                modifier = modifier
                    .alpha(cameraHudAlpha.coerceIn(0.35f, 1f))
                    .pointerInput(user.id, isMe) {
                        detectTapGestures(
                            onTap = {
                                onSelectHeroUserId(user.id)
                            },
                            onDoubleTap = {
                                if (isMe) onSwitchOwnCamera?.invoke()
                                else onSelectHeroUserId(user.id)
                            }
                        )
                    }
            )
        }
    }

    @Composable
    fun PortraitMediaStage(modifier: Modifier = Modifier, cornerRadius: Dp = 0.dp) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(Color.Black)
                .clipToBounds()
                .displayClarityFilter(DisplayEnhancementPrefs.clarityState)
        ) {
            mediaContent(this)
        }
    }

    val hasSeekBarVisible = showSeekBarPref && canSeek && !isLiveStream && onSeekTo != null && durationSec > 1.5f
    val bottomChromeOffsetDp = if (onSendMessage != null) 54.dp else 8.dp
    val chatOverlayBottomDp = if (hasSeekBarVisible) bottomChromeOffsetDp + 40.dp else bottomChromeOffsetDp + 6.dp
    var showPortraitChatStyle by remember { mutableStateOf(false) }
    val showAnySheet = showPortraitSettings || showPortraitMembers || showPortraitGames || showPortraitChatStyle
    val textShadow = Shadow(color = Color.Black.copy(alpha = 0.72f), offset = Offset(0f, 1f), blurRadius = 4f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF05080F))
                .imePadding()
                .onSizeChanged { s ->
                    rootW = s.width
                    rootH = s.height
                    if (!hasInitPipPos && s.width > 0 && s.height > 0) {
                        hasInitPipPos = true
                        val marginPx = with(density) { 10.dp.toPx() }
                        pipOffsetX = marginPx
                        pipOffsetY = with(density) { (topCutoutDp + 58.dp).toPx() }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            when {
                                isComposerFocused -> {
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                }
                                showPortraitSettings || showPortraitMembers || showPortraitGames -> {
                                    showPortraitSettings = false
                                    showPortraitMembers = false
                                    showPortraitGames = false
                                }
                                showPortraitTopBar -> {
                                    showPortraitTopBar = false
                                    showLayoutStrip = false
                                }
                            }
                        }
                    )
                }
        ) {
            // 1. Main Layout Body — video starts FLUSH at top = 0.dp behind the frameless overlaid top bar!
            when (portraitLayoutMode) {
                FullscreenHudPrefs.PORTRAIT_LAYOUT_HERO_HOST_PIP -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (heroCamUser != null) {
                            PortraitCamCard(
                                user = heroCamUser,
                                isHero = true,
                                cornerRadius = 0.dp,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            PortraitMediaStage(modifier = Modifier.fillMaxSize())
                        }

                        if (heroCamUser != null) {
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(pipOffsetX.roundToInt(), pipOffsetY.roundToInt()) }
                                    .size(width = 148.dp, height = 212.dp)
                                    .onSizeChanged { s ->
                                        pipWidthPx = s.width
                                        pipHeightPx = s.height
                                    }
                                    .shadow(12.dp, RoundedCornerShape(14.dp))
                                    .border(1.2.dp, Color(0xFF60A5FA).copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                                    .clip(RoundedCornerShape(14.dp))
                                    .pointerInput(Unit) {
                                        detectDragGestures { change, drag ->
                                            change.consume()
                                            val maxX = (rootW - pipWidthPx).coerceAtLeast(0).toFloat()
                                            val maxY = (rootH - pipHeightPx).coerceAtLeast(0).toFloat()
                                            pipOffsetX = (pipOffsetX + drag.x).coerceIn(0f, maxX)
                                            pipOffsetY = (pipOffsetY + drag.y).coerceIn(0f, maxY)
                                        }
                                    }
                            ) {
                                PortraitMediaStage(modifier = Modifier.fillMaxSize(), cornerRadius = 14.dp)
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xAA000000),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = "الفيديو • اسحب",
                                        fontSize = 8.sp,
                                        color = Color.White,
                                        fontFamily = TajawalFontFamily,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        if (otherCamUsers.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = chatOverlayBottomDp + 6.dp, start = 8.dp, end = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(otherCamUsers, key = { it.id }) { u ->
                                    PortraitCamCard(
                                        user = u,
                                        isHero = false,
                                        compact = true,
                                        cornerRadius = 10.dp,
                                        modifier = Modifier.size(width = 76.dp, height = 102.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                FullscreenHudPrefs.PORTRAIT_LAYOUT_DUAL_VERTICAL -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 0.dp, bottom = bottomChromeOffsetDp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().weight(1.25f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PortraitMediaStage(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                cornerRadius = 0.dp
                            )
                            if (heroCamUser != null) {
                                PortraitCamCard(
                                    user = heroCamUser,
                                    isHero = true,
                                    cornerRadius = 0.dp,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(Color(0xFF0F172A)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("بانتظار الكاميرا", color = Color.White.copy(0.6f), fontSize = 11.sp, fontFamily = TajawalFontFamily)
                                }
                            }
                        }
                        if (otherCamUsers.isNotEmpty()) {
                            val cols = if (otherCamUsers.size <= 2) 2 else if (otherCamUsers.size <= 4) 2 else 3
                            Column(
                                modifier = Modifier.fillMaxWidth().weight(0.9f).padding(horizontal = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                otherCamUsers.chunked(cols).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        row.forEach { u ->
                                            PortraitCamCard(
                                                user = u,
                                                isHero = false,
                                                compact = cols >= 3,
                                                cornerRadius = 10.dp,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                        }
                                        repeat((cols - row.size).coerceAtLeast(0)) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FullscreenHudPrefs.PORTRAIT_LAYOUT_LIVE_CHAT -> {
                    // Default Portrait Live-Broadcast Mode:
                    // Video fills upper stage cleanly; cameras sit INSIDE bottom edge of video (4 comfortably -> shrink for 5..8+);
                    // Chat is rendered in SharedDraggableLiveChatBox below (movable + bottom/side resizable, safely above gamepad!).
                    var videoBoxW by remember { mutableIntStateOf(0) }
                    var videoBoxH by remember { mutableIntStateOf(0) }
                    val videoHeightFraction = if (persistentOverlay != null) 0.42f else 0.56f
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .fillMaxHeight(videoHeightFraction)
                                .onSizeChanged { s ->
                                    videoBoxW = s.width
                                    videoBoxH = s.height
                                }
                        ) {
                            PortraitMediaStage(
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 0.dp
                            )
                            if (activeCameraUsers.isNotEmpty() && !showAnySheet) {
                                SharedPortraitDraggableCameraTray(
                                    activeCameraUsers = activeCameraUsers,
                                    rootWidthPx = if (videoBoxW > 0) videoBoxW else rootW,
                                    rootHeightPx = if (videoBoxH > 0) videoBoxH else (rootH * videoHeightFraction).roundToInt(),
                                    defaultBottomOffsetDp = 10.dp
                                ) { u, isCompact, tileW, tileH ->
                                    PortraitCamCard(
                                        user = u,
                                        isHero = heroCamUser?.id == u.id,
                                        compact = isCompact,
                                        cornerRadius = 9.dp,
                                        modifier = Modifier.size(width = tileW, height = tileH)
                                    )
                                }
                            }
                        }
                    }
                }

                FullscreenHudPrefs.PORTRAIT_LAYOUT_GROUP_GRID -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 0.dp, bottom = bottomChromeOffsetDp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        PortraitMediaStage(
                            modifier = Modifier.fillMaxWidth().height(198.dp),
                            cornerRadius = 0.dp
                        )
                        if (activeCameraUsers.isNotEmpty()) {
                            val cols = if (activeCameraUsers.size == 1) 1 else 2
                            Column(
                                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                activeCameraUsers.chunked(cols).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        row.forEach { u ->
                                            PortraitCamCard(
                                                user = u,
                                                isHero = heroCamUser?.id == u.id,
                                                cornerRadius = 10.dp,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                        }
                                        repeat((cols - row.size).coerceAtLeast(0)) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f).background(Color(0xFF0F172A)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("شغّل الكاميرا للمشاركة في الشبكة الجماعية", color = Color.White.copy(0.65f), fontSize = 12.sp, fontFamily = TajawalFontFamily)
                            }
                        }
                    }
                }

                FullscreenHudPrefs.PORTRAIT_LAYOUT_CINEMA_STAGE -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (heroCamUser != null) {
                            PortraitCamCard(
                                user = heroCamUser,
                                isHero = true,
                                cornerRadius = 0.dp,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            PortraitMediaStage(modifier = Modifier.fillMaxSize())
                        }
                        LazyRow(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(bottom = chatOverlayBottomDp + 4.dp, start = 8.dp, end = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            item("video_stage_card") {
                                Box(
                                    modifier = Modifier
                                        .size(width = 132.dp, height = 98.dp)
                                        .border(1.3.dp, Color(0xFF60A5FA), RoundedCornerShape(12.dp))
                                        .clip(RoundedCornerShape(12.dp))
                                ) {
                                    PortraitMediaStage(modifier = Modifier.fillMaxSize(), cornerRadius = 12.dp)
                                }
                            }
                            items(activeCameraUsers, key = { it.id }) { u ->
                                PortraitCamCard(
                                    user = u,
                                    isHero = heroCamUser?.id == u.id,
                                    compact = true,
                                    cornerRadius = 11.dp,
                                    modifier = Modifier.size(width = 74.dp, height = 98.dp)
                                )
                            }
                        }
                    }
                }

                else -> { // PORTRAIT_LAYOUT_SPLIT (Default: video fills stage + freely-draggable camera tray INSIDE bottom of video!)
                    Box(modifier = Modifier.fillMaxSize()) {
                        PortraitMediaStage(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = bottomChromeOffsetDp),
                            cornerRadius = 0.dp
                        )
                        if (activeCameraUsers.isNotEmpty() && !showAnySheet) {
                            SharedPortraitDraggableCameraTray(
                                activeCameraUsers = activeCameraUsers,
                                rootWidthPx = rootW,
                                rootHeightPx = rootH,
                                defaultBottomOffsetDp = if (persistentOverlay != null) bottomChromeOffsetDp + 206.dp else chatOverlayBottomDp + 6.dp
                            ) { u, isCompact, tileW, tileH ->
                                PortraitCamCard(
                                    user = u,
                                    isHero = heroCamUser?.id == u.id,
                                    compact = isCompact,
                                    cornerRadius = 9.dp,
                                    modifier = Modifier.size(width = tileW, height = tileH)
                                )
                            }
                        }
                    }
                }
            }

            // 1b. Passive edge vertical drag gestures: RIGHT = Volume, LEFT = Brightness (+ double-tap -10s/+10s seek)
            FullscreenEdgeGestureOverlay(
                mediaVolume = mediaVolume,
                onMediaVolumeChange = onMediaVolumeChange,
                enabled = !showAnySheet,
                edgeOnly = !interceptMediaTaps,
                canDoubleTapSeek = interceptMediaTaps && canSeek && !isLiveStream && onSeekTo != null && durationSec > 1.5f,
                currentPositionSec = positionSec,
                durationSec = durationSec,
                onSeekTo = onSeekTo,
                onDoubleTapCenter = if (interceptMediaTaps) { xFrac, yFrac ->
                    onEmitHeart(xFrac, yFrac, 2)
                } else null,
                modifier = Modifier.fillMaxSize()
            )

            // 1c. Persistent Games Room touch gamepad / controller overlay — lifted cleanly ABOVE the portrait chat composer bar!
            if (persistentOverlay != null && !showAnySheet) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomChromeOffsetDp + 8.dp)
                ) {
                    persistentOverlay.invoke(this)
                }
            }

            // 1d. Floating animated Red Heart reactions overlay
            FloatingHeartsOverlay(
                particles = heartParticles,
                onParticleFinished = onRemoveHeartParticle,
                modifier = Modifier.fillMaxSize()
            )

            // 2. Always-visible Frameless Portrait Top Header: Room Name + Viewer Count + Heart Counter + Close (X)
            //    Respects center punch-hole camera cutout cleanly! Clicking other buttons NEVER pops open hidden top bar!
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = if (showPortraitTopBar) {
                                listOf(Color(0xD0000000), Color(0x55000000), Color.Transparent)
                            } else {
                                listOf(Color(0x8A000000), Color.Transparent)
                            }
                        )
                    )
                    .padding(top = topCutoutDp, start = 10.dp, end = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Start corner (RTL Right): ALWAYS-visible Room Name + Viewer Count + Heart Counter (NO "مباشر" badge!)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = displayRoomTitle,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = TajawalFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(shadow = textShadow),
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Row(
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                showPortraitSettings = false
                                showPortraitGames = false
                                showPortraitMembers = !showPortraitMembers
                            }
                            .padding(horizontal = 2.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Visibility,
                            contentDescription = "المشاهدون",
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(14.5.dp)
                        )
                        Text(
                            text = "${roomUsers.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = TajawalFontFamily,
                            style = TextStyle(shadow = textShadow)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                onEmitHeart(0.22f, 0.78f, 1)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            .padding(horizontal = 2.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = "القلوب",
                            tint = Color(0xFFFB7185),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = formatHeartCount(heartCount),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFFE4E6),
                            fontFamily = TajawalFontFamily,
                            style = TextStyle(shadow = textShadow)
                        )
                    }
                }

                // End corner (RTL Left): Expandable frameless action icons + ALWAYS-visible frameless Close (X)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AnimatedVisibility(
                        visible = showPortraitTopBar,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(180))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (gamesPanelContent != null) {
                                FramelessTopIconButton(
                                    icon = Icons.Default.SportsEsports,
                                    contentDescription = "أدوات التحكم والألعاب",
                                    tint = if (showPortraitGames) Color(0xFF60A5FA) else Color.White,
                                    size = 30.dp,
                                    iconSize = 19.dp,
                                    onClick = {
                                        showPortraitSettings = false
                                        showPortraitMembers = false
                                        showPortraitGames = !showPortraitGames
                                    }
                                )
                            }
                            FramelessTopIconButton(
                                icon = Icons.Default.GridView,
                                contentDescription = "تقسيمات العرض",
                                tint = if (showLayoutStrip) Color(0xFFF472B6) else Color.White,
                                size = 30.dp,
                                iconSize = 19.dp,
                                onClick = {
                                    showLayoutStrip = !showLayoutStrip
                                    openPortraitTopBarBriefly()
                                }
                            )
                            FramelessTopIconButton(
                                icon = Icons.Default.TextFormat,
                                contentDescription = "إعدادات الدردشة والخط",
                                tint = if (showPortraitChatStyle) Color(0xFFC4B5FD) else Color.White,
                                size = 30.dp,
                                iconSize = 19.dp,
                                onClick = {
                                    showPortraitMembers = false
                                    showPortraitGames = false
                                    showPortraitSettings = false
                                    showPortraitChatStyle = !showPortraitChatStyle
                                }
                            )
                            FramelessTopIconButton(
                                icon = Icons.Default.Tune,
                                contentDescription = "إعدادات البث",
                                tint = if (showPortraitSettings) Color(0xFF60A5FA) else Color.White,
                                size = 30.dp,
                                iconSize = 19.dp,
                                onClick = {
                                    showPortraitMembers = false
                                    showPortraitGames = false
                                    showPortraitChatStyle = false
                                    showPortraitSettings = !showPortraitSettings
                                }
                            )
                            FramelessTopIconButton(
                                icon = Icons.Default.ScreenRotation,
                                contentDescription = "الوضع الأفقي",
                                tint = Color.White,
                                size = 30.dp,
                                iconSize = 19.dp,
                                onClick = onRotateToLandscape
                            )
                        }
                    }
                    FramelessTopIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "خروج من ملء الشاشة",
                        tint = Color.White,
                        size = 30.dp,
                        iconSize = 20.dp,
                        onClick = onExitFullscreen
                    )
                }
            }

            // 2b. Single tiny light reveal button when top bar auto-hides (positioned safely below center punch-hole camera!)
            AnimatedVisibility(
                visible = !showPortraitTopBar && !showAnySheet,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(150)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topCutoutDp + 30.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 34.dp, height = 22.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x5A000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { openPortraitTopBarBriefly() }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "إظهار الأدوات",
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // 2c. Switchable 6 Portrait Layout Pills (auto-hides along with top bar!)
            AnimatedVisibility(
                visible = showPortraitTopBar && showLayoutStrip && !showAnySheet,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
                exit = fadeOut(tween(160)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = topCutoutDp + 38.dp, start = 10.dp, end = 10.dp)
            ) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(portraitLayouts) { (mode, label) ->
                        val sel = portraitLayoutMode == mode
                        Surface(
                            onClick = {
                                onPortraitLayoutChange(mode)
                                openPortraitTopBarBriefly()
                            },
                            shape = RoundedCornerShape(50),
                            color = if (sel) Color(0xFFEC4899).copy(alpha = 0.90f) else Color(0x990F172A),
                            border = BorderStroke(0.8.dp, if (sel) Color(0xFFF9A8D4) else Color.White.copy(alpha = 0.22f))
                        ) {
                            Text(
                                text = label,
                                fontSize = 9.5.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = Color.White,
                                fontFamily = TajawalFontFamily,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // 2d. Borderless, lightly-shaded, freely movable & resizable live chat box across ALL Portrait modes (always clear of gamepad buttons!)
            val showFloatingChatBubbles = !showAnySheet
            val floatingChatBottomDp = if (persistentOverlay != null) bottomChromeOffsetDp + 206.dp else chatOverlayBottomDp
            if (showFloatingChatBubbles) {
                SharedDraggableLiveChatBox(
                    roomUsers = roomUsers,
                    chatMessages = chatMessages,
                    isLandscape = false,
                    avoidBottomGamepad = persistentOverlay != null,
                    rootWidthPx = rootW,
                    rootHeightPx = rootH,
                    defaultTopReserveDp = topCutoutDp + 44.dp,
                    defaultBottomReserveDp = floatingChatBottomDp,
                    showEmptyHint = portraitLayoutMode == FullscreenHudPrefs.PORTRAIT_LAYOUT_LIVE_CHAT,
                    onOpenSettings = {
                        showPortraitSettings = false
                        showPortraitMembers = false
                        showPortraitGames = false
                        showPortraitChatStyle = true
                    }
                )
            }

            // 3. Bottom Translucent Seek Bar + Live Timestamp Preview (when seekable & not live)
            if (hasSeekBarVisible && onSeekTo != null) {
                val safeDur = durationSec.coerceAtLeast(1f)
                val dispPos = if (isScrubbingSeek) scrubSec.coerceIn(0f, safeDur) else positionSec.coerceIn(0f, safeDur)
                val frac = (dispPos / safeDur).coerceIn(0f, 1f)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = bottomChromeOffsetDp + 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isScrubbingSeek) {
                        val bubbleW = 104.dp
                        val bubbleH = 60.dp
                        val trackWPx = seekTrackW.coerceAtLeast(1)
                        val bubbleWPx = with(density) { bubbleW.toPx() }
                        val rawX = (frac * trackWPx) - (bubbleWPx / 2f)
                        val clampedX = rawX.coerceIn(0f, (trackWPx - bubbleWPx).coerceAtLeast(0f))
                        val thumbUrl = previewThumbnailUrlProvider?.invoke(dispPos).orEmpty()
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = Color(0xE60B1220),
                                border = BorderStroke(1.1.dp, Color(0xFF60A5FA)),
                                modifier = Modifier
                                    .offset { IntOffset(clampedX.roundToInt(), 0) }
                                    .size(width = bubbleW, height = bubbleH)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    val bmp = seekPreviewBmp
                                    if (bmp != null && !bmp.isRecycled) {
                                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else if (thumbUrl.isNotBlank()) {
                                        AsyncImage(model = thumbUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color(0xC8000000),
                                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)
                                    ) {
                                        Text(
                                            text = formatFullscreenTime(dispPos),
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            fontFamily = TajawalFontFamily,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x780B1220),
                        border = BorderStroke(0.7.dp, Color.White.copy(0.16f)),
                        modifier = Modifier.fillMaxWidth().onSizeChanged { seekTrackW = it.width }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(formatFullscreenTime(dispPos), fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                            Slider(
                                value = dispPos,
                                onValueChange = { v ->
                                    isScrubbingSeek = true
                                    scrubSec = v.coerceIn(0f, safeDur)
                                },
                                onValueChangeFinished = {
                                    isScrubbingSeek = false
                                    onSeekTo(scrubSec.coerceIn(0f, safeDur))
                                },
                                valueRange = 0f..safeDur,
                                modifier = Modifier.weight(1f).height(20.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFF60A5FA),
                                    activeTrackColor = Color(0xFF3B82F6),
                                    inactiveTrackColor = Color.White.copy(0.24f)
                                )
                            )
                            Text(formatFullscreenTime(safeDur), fontSize = 8.5.sp, color = Color.White.copy(0.78f), fontFamily = TajawalFontFamily)
                        }
                    }
                }
            }

            // 4. Portrait Bottom Action Bar (Quick Arabic RTL chat + Mic + Camera + Mute)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (onSendMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xAA0F172A),
                        border = BorderStroke(0.9.dp, Color.White.copy(0.22f)),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (composerFieldValue.text.isEmpty()) {
                                    Text(
                                        text = "اكتب تعليقاً...",
                                        fontSize = 11.sp,
                                        color = Color.White.copy(0.55f),
                                        fontFamily = TajawalFontFamily,
                                        style = TextStyle(textDirection = TextDirection.Rtl)
                                    )
                                }
                                BasicTextField(
                                    value = composerFieldValue,
                                    onValueChange = { composerFieldValue = it },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        textDirection = TextDirection.ContentOrRtl,
                                        textAlign = TextAlign.Start
                                    ),
                                    cursorBrush = SolidColor(Color(0xFF60A5FA)),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            val txt = composerFieldValue.text.trim()
                                            if (txt.isNotEmpty()) {
                                                onSendMessage(txt)
                                                composerFieldValue = TextFieldValue("")
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                            }
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { st ->
                                            isComposerFocused = st.isFocused
                                        }
                                )
                            }
                            if (composerFieldValue.text.isNotBlank()) {
                                IconButton(
                                    onClick = {
                                        val txt = composerFieldValue.text.trim()
                                        if (txt.isNotEmpty()) {
                                            onSendMessage(txt)
                                            composerFieldValue = TextFieldValue("")
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                        }
                                    },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(Icons.Default.Send, contentDescription = "إرسال", tint = Color(0xFF60A5FA), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                // Quick floating Red Heart reaction button
                FullscreenIconChip(
                    icon = Icons.Default.Favorite,
                    contentDescription = "إرسال قلب",
                    active = true,
                    activeColor = Color(0xFFE11D48),
                    size = 36.dp,
                    iconSize = 18.dp,
                    onClick = {
                        onEmitHeart(0.14f, 0.84f, 1)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                )
                if (onToggleMediaMute != null) {
                    FullscreenIconChip(
                        icon = if (isMediaMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        contentDescription = "صوت الفيديو",
                        active = isMediaMuted,
                        activeColor = Color(0xFFDC2626),
                        size = 36.dp,
                        iconSize = 18.dp,
                        onClick = onToggleMediaMute
                    )
                }
                if (onToggleMic != null) {
                    FullscreenIconChip(
                        icon = if (isLocalTalking) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = "المايك",
                        active = isLocalTalking,
                        activeColor = Color(0xFF10B981),
                        size = 36.dp,
                        iconSize = 18.dp,
                        onClick = onToggleMic
                    )
                }
                if (onToggleCamera != null) {
                    FullscreenIconChip(
                        icon = if (isLocalCameraActive) Icons.Default.Videocam else Icons.Default.VideocamOff,
                        contentDescription = "الكاميرا",
                        active = isLocalCameraActive,
                        activeColor = Color(0xFF2563EB),
                        size = 36.dp,
                        iconSize = 18.dp,
                        onClick = onToggleCamera
                    )
                }
            }

            // 5. Portrait-Fitted Settings Panel (includes Dynamic Video Quality Selector!)
            AnimatedVisibility(
                visible = showPortraitSettings,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xF00B1220),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                    shadowElevation = 18.dp,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 490.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "إعدادات البث العمودي",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = TajawalFontFamily
                            )
                            IconButton(onClick = { showPortraitSettings = false }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(0.8f), modifier = Modifier.size(18.dp))
                            }
                        }

                        // Quick toggles: Fill/Fit + Seek Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                onClick = onToggleFillScreen,
                                shape = RoundedCornerShape(10.dp),
                                color = if (isFillScreen) Color(0xFF2563EB).copy(0.85f) else Color.White.copy(0.08f),
                                border = BorderStroke(0.8.dp, if (isFillScreen) Color(0xFF93C5FD) else Color.White.copy(0.18f)),
                                modifier = Modifier.weight(1f).height(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (isFillScreen) "ملء الشاشة الكامل" else "الأبعاد الأصلية", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                                }
                            }
                            Surface(
                                onClick = onToggleSeekBarPref,
                                shape = RoundedCornerShape(10.dp),
                                color = if (showSeekBarPref) Color(0xFF2563EB).copy(0.85f) else Color.White.copy(0.08f),
                                border = BorderStroke(0.8.dp, if (showSeekBarPref) Color(0xFF93C5FD) else Color.White.copy(0.18f)),
                                modifier = Modifier.weight(1f).height(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (showSeekBarPref) "شريط التقديم ظاهر" else "شريط التقديم مخفي", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                                }
                            }
                        }

                        // Quick Chat Typography & Style Studio button
                        Surface(
                            onClick = {
                                showPortraitSettings = false
                                showPortraitChatStyle = true
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF7C3AED).copy(alpha = 0.78f),
                            border = BorderStroke(0.8.dp, Color(0xFFC4B5FD).copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth().height(34.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.TextFormat, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("إعدادات الدردشة والخط والحركة", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            }
                        }

                        // Dynamic Video Quality Selector (YouTube, M3U, Movies, TV)
                        if (onSelectQuality != null && availableQualities.isNotEmpty()) {
                            SharedQualitySelectorRow(
                                availableQualities = availableQualities,
                                selectedQuality = selectedQuality,
                                onSelectQuality = onSelectQuality
                            )
                        }

                        // Volume Slider
                        if (onMediaVolumeChange != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("مستوى صوت الفيديو", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.88f), fontFamily = TajawalFontFamily)
                                    Text("${(mediaVolume * 100).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                                }
                                Slider(
                                    value = mediaVolume.coerceIn(0f, 1f),
                                    onValueChange = { onMediaVolumeChange(it) },
                                    valueRange = 0f..1f,
                                    modifier = Modifier.fillMaxWidth().height(24.dp),
                                    colors = SliderDefaults.colors(thumbColor = Color(0xFF60A5FA), activeTrackColor = Color(0xFF3B82F6), inactiveTrackColor = Color.White.copy(0.2f))
                                )
                            }
                        }

                        // Camera Opacity
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("شفافية الكاميرات", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.88f), fontFamily = TajawalFontFamily)
                                Text("${(cameraHudAlpha * 100).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                            }
                            Slider(
                                value = cameraHudAlpha.coerceIn(0.25f, 1f),
                                onValueChange = { onCameraAlphaChange(it.coerceIn(0.25f, 1f)) },
                                valueRange = 0.25f..1f,
                                modifier = Modifier.fillMaxWidth().height(24.dp),
                                colors = SliderDefaults.colors(thumbColor = Color(0xFF60A5FA), activeTrackColor = Color(0xFF3B82F6), inactiveTrackColor = Color.White.copy(0.2f))
                            )
                        }

                        // Camera Size selector (Small / Medium / Large)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text("حجم الكاميرات:", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            listOf(
                                FullscreenHudPrefs.CAMERA_SIZE_SMALL to "صغير",
                                FullscreenHudPrefs.CAMERA_SIZE_MEDIUM to "وسط",
                                FullscreenHudPrefs.CAMERA_SIZE_LARGE to "كبير"
                            ).forEach { (mode, label) ->
                                val sel = cameraSizeMode == mode
                                Surface(
                                    onClick = { onCameraSizeChange(mode) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (sel) Color(0xFF2563EB).copy(0.88f) else Color.White.copy(0.08f),
                                    border = BorderStroke(0.8.dp, if (sel) Color(0xFF93C5FD) else Color.White.copy(0.14f)),
                                    modifier = Modifier.weight(1f).height(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(label, fontSize = 9.5.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = Color.White, fontFamily = TajawalFontFamily)
                                    }
                                }
                            }
                        }

                        // Pick hero camera in Portrait Mode!
                        if (activeCameraUsers.isNotEmpty()) {
                            Text("اختر الكاميرا الرئيسية (العرض الطولي):", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(activeCameraUsers, key = { it.id }) { u ->
                                    val isSel = heroCamUser?.id == u.id
                                    Surface(
                                        onClick = { onSelectHeroUserId(u.id) },
                                        shape = RoundedCornerShape(50),
                                        color = if (isSel) Color(0xFF2563EB) else Color.White.copy(0.10f),
                                        border = BorderStroke(0.8.dp, if (isSel) Color(0xFF93C5FD) else Color.White.copy(0.18f))
                                    ) {
                                        Text(
                                            text = u.name.ifBlank { "عضو" },
                                            fontSize = 9.5.sp,
                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                            color = Color.White,
                                            fontFamily = TajawalFontFamily,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Clarity & Brightness Sliders
                        SharedDisplayEnhancementSliders(isDark = true, onInteract = {})

                        // Landscape camera layout shortcut
                        Text("تقسيم الكاميرات في الوضع الأفقي:", fontSize = 10.sp, color = Color.White.copy(0.85f), fontFamily = TajawalFontFamily)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(
                                listOf(
                                    FullscreenHudPrefs.CAM_LAYOUT_GRID to "شبكة",
                                    FullscreenHudPrefs.CAM_LAYOUT_HOST_BIG to "المضيف كبير",
                                    FullscreenHudPrefs.CAM_LAYOUT_DUAL_BIG to "كاميرتان",
                                    FullscreenHudPrefs.CAM_LAYOUT_SPEAKER_BIG to "المتحدث كبير",
                                    FullscreenHudPrefs.CAM_LAYOUT_VERTICAL_STRIP to "عمودي",
                                    FullscreenHudPrefs.CAM_LAYOUT_HORIZONTAL_STRIP to "أفقي",
                                    FullscreenHudPrefs.CAM_LAYOUT_PIP_STACK to "داخل صورة"
                                )
                            ) { (mode, label) ->
                                val sel = cameraLayoutMode == mode
                                Surface(
                                    onClick = { onCameraLayoutChange(mode) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (sel) Color(0xFF7C3AED).copy(0.88f) else Color.White.copy(0.08f),
                                    border = BorderStroke(0.8.dp, if (sel) Color(0xFFC4B5FD) else Color.White.copy(0.14f))
                                ) {
                                    Text(label, fontSize = 9.sp, color = Color.White, fontFamily = TajawalFontFamily, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                }
                            }
                        }
                    }
                }
            }

            // 5b. Portrait Games Room Controls & Controller Types/Styles Sheet
            if (gamesPanelContent != null) {
                AnimatedVisibility(
                    visible = showPortraitGames,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xF00B1220),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                        shadowElevation = 18.dp,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "إعدادات اللعبة وأداة التحكم",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontFamily = TajawalFontFamily
                                )
                                IconButton(onClick = { showPortraitGames = false }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(0.8f), modifier = Modifier.size(18.dp))
                                }
                            }
                            gamesPanelContent { }
                        }
                    }
                }
            }

            // 6. Portrait Members & Permissions Sheet
            AnimatedVisibility(
                visible = showPortraitMembers,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xF00B1220),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("الأعضاء والصلاحيات (${roomUsers.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                            IconButton(onClick = { showPortraitMembers = false }, modifier = Modifier.size(26.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White.copy(0.8f), modifier = Modifier.size(18.dp))
                            }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(roomUsers, key = { it.id }) { u ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(0.06f))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(u.name.ifBlank { "عضو" }, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = TajawalFontFamily)
                                        Text(u.role.ifBlank { "مشاهد" }, fontSize = 9.sp, color = Color(0xFF93C5FD), fontFamily = TajawalFontFamily)
                                    }
                                    if (canManageMembers && onMemberAction != null && !u.id.equals(currentUserId, ignoreCase = true)) {
                                        Surface(
                                            onClick = { onMemberAction(u, if (u.isMutedVoice) "UNMUTE_VOICE" else "MUTE_VOICE") },
                                            shape = CircleShape,
                                            color = if (u.isMutedVoice) Color(0xFFDC2626) else Color(0xFF10B981),
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(if (u.isMutedVoice) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 7. Portrait Live Chat Typography & Behavior Studio Sheet
            if (showPortraitChatStyle) {
                SharedLiveChatStyleSheet(
                    isLandscape = false,
                    onDismiss = { showPortraitChatStyle = false }
                )
            }
        }
    }
}
