package com.almahala.netplay.ui.compose

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.almahala.netplay.CallActivity
import com.almahala.netplay.UserManager
import com.almahala.netplay.network.CallSignalingManager
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import com.almahala.netplay.network.MessageNotificationHelper
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class MessageStatus {
    SENDING,
    SENT,
    DELIVERED,
    READ,
    FAILED
}

sealed class MessageContent {
    data class Text(val text: String) : MessageContent()
    data class Photo(val urls: List<String>) : MessageContent()
    data class Document(
        val name: String,
        val size: String,
        val type: String,
        val mediaUrl: String = "",
        val durationSec: Int = 0
    ) : MessageContent()
    data class Location(val address: String, val city: String, val country: String) : MessageContent()
    data class Snap(val timer: Int) : MessageContent()
    data class Call(val callId: String, val isVideo: Boolean, val statusText: String) : MessageContent()
}

data class Message(
    val id: String,
    val content: MessageContent,
    val timestamp: String,
    val isOutgoing: Boolean,
    val status: MessageStatus = MessageStatus.DELIVERED,
    val timestampMs: Long = System.currentTimeMillis(),
    val clientMessageId: String = id,
    val replyToId: String = "",
    val replyToSender: String = "",
    val replyToText: String = "",
    val replyToType: String = "TEXT",
    val isEdited: Boolean = false
)

private fun summarizeMessageForReplyOrShare(message: Message): Pair<String, String> {
    return when (val c = message.content) {
        is MessageContent.Text -> c.text to "TEXT"
        is MessageContent.Photo -> "📷 صورة" to "IMAGE"
        is MessageContent.Document -> (if (c.type == "audio") "🎤 رسالة صوتية" else "📎 ${c.name}") to c.type.uppercase()
        is MessageContent.Location -> "📍 ${c.address}" to "LOCATION"
        is MessageContent.Call -> c.statusText to "CALL"
        is MessageContent.Snap -> "رسالة مؤقتة" to "SNAP"
    }
}

data class FullscreenPhotoViewerData(
    val url: String,
    val messageId: String,
    val timestamp: String,
    val isOutgoing: Boolean,
    val senderName: String
)

object ChatMediaCache {
    private val memoryMap = ConcurrentHashMap<String, String>()

    fun register(context: Context, key: String, localPath: String) {
        if (key.isBlank() || localPath.isBlank()) return
        val f = File(localPath)
        if (!f.exists() || f.length() == 0L) return
        memoryMap[key] = localPath
        try {
            context.getSharedPreferences("chat_media_registry", Context.MODE_PRIVATE)
                .edit()
                .putString(key, localPath)
                .apply()
        } catch (_: Exception) {}
    }

    fun get(context: Context, key: String): String? {
        if (key.isBlank()) return null
        val mem = memoryMap[key]
        if (!mem.isNullOrEmpty()) {
            val f = File(mem)
            if (f.exists() && f.length() > 0) return mem
        }
        return try {
            val disk = context.getSharedPreferences("chat_media_registry", Context.MODE_PRIVATE)
                .getString(key, null)
            if (!disk.isNullOrEmpty()) {
                val f = File(disk)
                if (f.exists() && f.length() > 0) {
                    memoryMap[key] = disk
                    disk
                } else null
            } else null
        } catch (_: Exception) { null }
    }
}

fun isNetworkAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } else {
        @Suppress("DEPRECATION")
        val networkInfo = cm.activeNetworkInfo ?: return false
        @Suppress("DEPRECATION")
        networkInfo.isConnected
    }
}

fun resolveMediaUrlString(context: Context, rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return ""
    val baseUrl = CloudflareClient.getBaseUrl(context).trimEnd('/')
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        if (trimmed.contains("/media/")) {
            val mediaPath = trimmed.substringAfter("/media/").trimStart('/')
            return "$baseUrl/media/$mediaPath"
        }
        if (trimmed.contains("ahmed1986y.com") || trimmed.contains("ahmed1986y5.workers.dev")) {
            val key = trimmed.substringAfterLast("/").trimStart('/')
            return "$baseUrl/media/uploads/$key"
        }
        return trimmed
    }
    val cleanKey = trimmed.removePrefix("/media/").removePrefix("media/").removePrefix("/")
    return "$baseUrl/media/$cleanKey"
}

private val inFlightMediaDownloads = ConcurrentHashMap.newKeySet<String>()

fun ensureMediaCachedLocally(context: Context, rawUrl: String, messageId: String? = null) {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank() || trimmed.startsWith("/") || trimmed.startsWith("file://") || trimmed.startsWith("content://") || trimmed.startsWith("data:image")) return

    val resolvedUrl = resolveMediaUrlString(context, trimmed)
    if (!resolvedUrl.startsWith("http://") && !resolvedUrl.startsWith("https://")) return

    val mediaDir = File(context.filesDir, "chat_media").apply { mkdirs() }
    val safeHash = Math.abs(resolvedUrl.hashCode()).toString()
    val simpleName = resolvedUrl.substringAfterLast("/").substringBefore("?").ifBlank { "file" }
    val localFile = File(mediaDir, "cache_${safeHash}_$simpleName")

    if (localFile.exists() && localFile.length() > 0) {
        ChatMediaCache.register(context, trimmed, localFile.absolutePath)
        ChatMediaCache.register(context, resolvedUrl, localFile.absolutePath)
        if (!messageId.isNullOrEmpty()) ChatMediaCache.register(context, messageId, localFile.absolutePath)
        return
    }

    if (!inFlightMediaDownloads.add(resolvedUrl)) return
    val appCtx = context.applicationContext
    CoroutineScope(Dispatchers.IO).launch {
        try {
            val bytes = CloudflareClient.downloadBytes(resolvedUrl)
            if (bytes != null && bytes.isNotEmpty()) {
                val tempFile = File(mediaDir, "temp_${safeHash}_$simpleName")
                tempFile.writeBytes(bytes)
                tempFile.renameTo(localFile)
                ChatMediaCache.register(appCtx, trimmed, localFile.absolutePath)
                ChatMediaCache.register(appCtx, resolvedUrl, localFile.absolutePath)
                if (!messageId.isNullOrEmpty()) ChatMediaCache.register(appCtx, messageId, localFile.absolutePath)
            }
        } catch (_: Exception) {
        } finally {
            inFlightMediaDownloads.remove(resolvedUrl)
        }
    }
}

fun resolveMediaUrl(context: Context, rawUrl: String, messageId: String? = null): Any {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty() && messageId.isNullOrEmpty()) return ""

    // 0. Check ChatMediaCache first for instant zero-latency loading
    if (!messageId.isNullOrEmpty()) {
        val cached = ChatMediaCache.get(context, messageId)
        if (!cached.isNullOrEmpty()) {
            val f = File(cached)
            if (f.exists() && f.length() > 0) return f
        }
    }
    if (trimmed.isNotEmpty()) {
        val cached = ChatMediaCache.get(context, trimmed)
        if (!cached.isNullOrEmpty()) {
            val f = File(cached)
            if (f.exists() && f.length() > 0) return f
        }
    }

    // 1. Direct local absolute file or file:// path
    if (trimmed.startsWith("/") || trimmed.startsWith("file://")) {
        val cleanPath = if (trimmed.startsWith("file://")) trimmed.removePrefix("file://") else trimmed
        val file = File(cleanPath)
        if (file.exists() && file.length() > 0) {
            if (!messageId.isNullOrEmpty()) ChatMediaCache.register(context, messageId, file.absolutePath)
            ChatMediaCache.register(context, trimmed, file.absolutePath)
            return file
        }
    }

    if (trimmed.startsWith("content://")) {
        return Uri.parse(trimmed)
    }

    // 2. Base64
    if (trimmed.startsWith("data:image")) {
        return try {
            val base64Data = trimmed.substringAfter("base64,")
            android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
        } catch (_: Exception) {
            trimmed
        }
    }

    // 3. Search local media storage directories & cache
    try {
        val mediaDirs = listOf(
            File(context.filesDir, "chat_media"),
            File(context.cacheDir, "chat_media"),
            context.filesDir,
            context.cacheDir
        )
        val simpleName = trimmed.substringAfterLast("/")
        val safeHash = Math.abs(trimmed.hashCode()).toString()
        val candidateNames = mutableListOf(
            trimmed,
            simpleName,
            "cache_${safeHash}_$simpleName",
            "img_$trimmed",
            "img_$simpleName"
        )
        if (!messageId.isNullOrEmpty()) {
            candidateNames.add("img_$messageId")
            candidateNames.add(messageId)
            candidateNames.add("img_${messageId}_$simpleName")
            candidateNames.add("img_${messageId}_$trimmed")
        }

        for (dir in mediaDirs) {
            if (!dir.exists()) continue
            for (candidate in candidateNames) {
                val f = File(dir, candidate)
                if (f.exists() && f.length() > 0) {
                    if (!messageId.isNullOrEmpty()) ChatMediaCache.register(context, messageId, f.absolutePath)
                    ChatMediaCache.register(context, trimmed, f.absolutePath)
                    return f
                }
            }
            if (!messageId.isNullOrEmpty()) {
                val matching = dir.listFiles { file ->
                    file.name.contains(messageId) && file.length() > 0
                }
                if (!matching.isNullOrEmpty()) {
                    val f = matching[0]
                    ChatMediaCache.register(context, messageId, f.absolutePath)
                    return f
                }
            }
        }
    } catch (_: Exception) {}

    // Trigger local background download & permanent cache for remote URL
    ensureMediaCachedLocally(context, trimmed, messageId)

    return resolveMediaUrlString(context, trimmed)
}

fun saveImageToGallery(context: Context, model: Any, onResult: (Boolean, String) -> Unit) {
    CoroutineScope(Dispatchers.IO).launch {
        try {
            var bitmap: Bitmap? = null
            if (model is File && model.exists()) {
                bitmap = BitmapFactory.decodeFile(model.absolutePath)
            } else if (model is String && model.startsWith("/")) {
                val f = File(model)
                if (f.exists()) bitmap = BitmapFactory.decodeFile(f.absolutePath)
            }

            if (bitmap == null) {
                val loader = ImageLoader(context)
                val req = ImageRequest.Builder(context)
                    .data(model)
                    .allowHardware(false)
                    .build()
                val result = (loader.execute(req) as? SuccessResult)?.drawable
                if (result is BitmapDrawable) {
                    bitmap = result.bitmap
                }
            }

            if (bitmap != null) {
                val fileName = "IMG_${System.currentTimeMillis()}.jpg"
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AlMahalla")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }

                val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (imageUri != null) {
                    resolver.openOutputStream(imageUri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        contentValues.clear()
                        contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(imageUri, contentValues, null, null)
                    }
                    withContext(Dispatchers.Main) {
                        onResult(true, "تم حفظ الصورة في استوديو الصور بنجاح")
                    }
                    return@launch
                }
            }
            withContext(Dispatchers.Main) {
                onResult(false, "تعذر حفظ الصورة في المعرض")
            }
        } catch (e: Exception) {
            e.printStackTrace()
            withContext(Dispatchers.Main) {
                onResult(false, "حدث خطأ أثناء حفظ الصورة")
            }
        }
    }
}

fun shareImageContent(context: Context, model: Any) {
    try {
        val shareText = if (model is File) "صورة من تطبيق المحله جات" else model.toString()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        context.startActivity(Intent.createChooser(intent, "مشاركة الصورة"))
    } catch (_: Exception) {}
}

private fun openUriStreamSafe(context: Context, uri: Uri): java.io.InputStream? {
    try {
        context.contentResolver.openInputStream(uri)?.let { return it }
    } catch (_: Exception) {}
    val rawPath = uri.path
    if ((uri.scheme == null || uri.scheme == "file") && !rawPath.isNullOrBlank()) {
        val f = File(rawPath)
        if (f.exists() && f.canRead()) {
            return f.inputStream()
        }
    }
    return null
}

private fun readRawUriBytes(context: Context, uri: Uri): ByteArray? {
    return try {
        openUriStreamSafe(context, uri)?.use { it.readBytes() }
    } catch (_: Throwable) {
        null
    }
}

private fun readAndPrepareMediaBytes(context: Context, uri: Uri, isImage: Boolean): ByteArray? {
    return try {
        if (!isImage) {
            return readRawUriBytes(context, uri)
        }

        // 1. Read EXIF orientation safely from stream without loading raw multi-MB pixels
        val orientation = try {
            openUriStreamSafe(context, uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        // 2. Decode bounds first directly from InputStream
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openUriStreamSafe(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) {
            return readRawUriBytes(context, uri)
        }

        // 3. Calculate subsampling factor for fast decode <= 1280px
        var sampleSize = 1
        while (srcW / sampleSize > 1280 || srcH / sampleSize > 1280) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        var bitmap = openUriStreamSafe(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return readRawUriBytes(context, uri)

        // 4. Apply EXIF rotation/flip if needed
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        }
        if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) bitmap.recycle()
            bitmap = rotated
        }

        // 5. Fine-scale to max 1280px
        val maxSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxSide > 1280) {
            val ratio = 1280f / maxSide.toFloat()
            val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true).also {
                if (it != bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        scaled.recycle()
        val compressed = out.toByteArray()
        if (compressed.isNotEmpty()) compressed else readRawUriBytes(context, uri)
    } catch (_: OutOfMemoryError) {
        readRawUriBytes(context, uri)
    } catch (_: Exception) {
        readRawUriBytes(context, uri)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatDetailScreen(
    targetUserId: String = "",
    userName: String = "محادثة",
    isOnline: Boolean = false,
    isTyping: Boolean = false,
    avatarUrl: String = "",
    onNavigateBack: () -> Unit,
    onOpenProfile: (userId: String, userName: String) -> Unit = { _, _ -> },
    initialMessages: List<Message> = emptyList()
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val myId = remember { CloudflareClient.getCurrentUserId(context) }
    val myUsername = remember { CloudflareClient.getCurrentUsername(context) }
    var effectiveTargetId by remember(targetUserId) { mutableStateOf(targetUserId) }
    val convId = remember(effectiveTargetId, myId) {
        CloudflareClient.getConversationId(myId, effectiveTargetId)
    }

    var resolvedDisplayName by remember(targetUserId, userName) {
        mutableStateOf(
            CloudflareClient.pickBestHumanName(
                userName,
                CloudflareClient.getCachedUserDisplayName(context, targetUserId, userName)
            )
        )
    }

    var resolvedAvatar by remember(targetUserId, userName, avatarUrl) {
        mutableStateOf(
            CloudflareClient.normalizeAvatarUrl(context, avatarUrl)
                .ifBlank { CloudflareClient.getCachedUserAvatar(context, targetUserId, userName) }
        )
    }

    // Load initial cached messages quickly in memory without blocking main thread on disk scans
    val initialLocal = remember(convId) {
        val cached = CloudflareClient.getLocalChatMessages(context, convId)
        if (cached.isNotEmpty()) {
            val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
            cached.mapNotNull { m ->
                val rawMedia = m.mediaUrl.ifEmpty { m.content }
                val mType = m.type.trim().lowercase()
                if (mType in setOf("call_ended", "call_declined", "call_accepted", "typing", "presence", "ping", "pong", "system")) return@mapNotNull null
                if ((mType.isEmpty() || mType == "text") && m.content.isBlank()) return@mapNotNull null
                val content = when (mType) {
                    "image" -> MessageContent.Photo(listOf(rawMedia))
                    "call", "audio_call" -> MessageContent.Call(m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }, isVideo = false, statusText = m.content.ifBlank { "مكالمة صوتية" })
                    "video_call" -> MessageContent.Call(m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }, isVideo = true, statusText = m.content.ifBlank { "مكالمة فيديو" })
                    "file", "audio", "video" -> MessageContent.Document(
                        name = m.fileName.ifEmpty { m.content.ifBlank { if (mType == "audio") "رسالة صوتية" else "ملف" } },
                        size = if (mType == "audio") (if (m.duration > 0) "${m.duration} ثانية" else "رسالة صوتية") else "ملف",
                        type = mType,
                        mediaUrl = m.mediaUrl.ifBlank { rawMedia },
                        durationSec = m.duration
                    )
                    else -> MessageContent.Text(m.content.trim())
                }
                val time = fmt.format(Date(m.createdAt))
                val msgStatus = when (m.msgStatus) {
                    "failed" -> MessageStatus.FAILED
                    "sending" -> MessageStatus.SENDING
                    "read" -> MessageStatus.READ
                    "delivered" -> MessageStatus.DELIVERED
                    "sent" -> MessageStatus.SENT
                    else -> if (m.isRead) MessageStatus.READ else if (m.isDelivered) MessageStatus.DELIVERED else MessageStatus.SENT
                }
                Message(
                    id = m.id,
                    content = content,
                    timestamp = time,
                    isOutgoing = m.isOutgoing,
                    status = msgStatus,
                    timestampMs = m.createdAt,
                    clientMessageId = m.id,
                    replyToId = m.replyToId,
                    replyToSender = m.replyToSender,
                    replyToText = m.replyToText,
                    replyToType = m.replyToType.ifBlank { "TEXT" },
                    isEdited = m.isEdited
                )
            }
        } else {
            initialMessages
        }
    }

    var messages by remember { mutableStateOf(initialLocal) }
    val initialLastIndex = remember { if (initialLocal.isNotEmpty()) initialLocal.size - 1 else 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialLastIndex)
    var isFirstLoad by remember { mutableStateOf(true) }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    // Full screen photo viewer & long-press multi-select / reply / edit state
    var activePhotoViewer by remember { mutableStateOf<FullscreenPhotoViewerData?>(null) }
    var activeContextMessage by remember { mutableStateOf<Message?>(null) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedMessageIds.isNotEmpty()
    var replyingToMessage by remember { mutableStateOf<Message?>(null) }
    var editingMessage by remember { mutableStateOf<Message?>(null) }
    var showMultiDeleteDialog by remember { mutableStateOf(false) }

    androidx.activity.compose.BackHandler(
        enabled = isSelectionMode || replyingToMessage != null || editingMessage != null
    ) {
        when {
            isSelectionMode -> selectedMessageIds = emptySet()
            editingMessage != null -> editingMessage = null
            replyingToMessage != null -> replyingToMessage = null
        }
    }

    // Story viewing state
    var showStoryDialog by remember { mutableStateOf(false) }
    var activeStoryToView by remember { mutableStateOf<UserStory?>(null) }
    var showNoStoryNotice by remember { mutableStateOf(false) }

    // Live presence, last seen & typing state
    var isTargetOnline by remember { mutableStateOf(isOnline) }
    var targetLastSeenMs by remember(effectiveTargetId) {
        mutableLongStateOf(CloudflareClient.getCachedLastSeenMs(effectiveTargetId))
    }
    var isRemoteTyping by remember { mutableStateOf(false) }
    var lastReadReceiptSentAt by remember(effectiveTargetId) { mutableLongStateOf(0L) }
    var canCommunicate by remember(effectiveTargetId, targetUserId, userName) {
        mutableStateOf(
            CloudflareClient.canCommunicateWithUser(
                context = context,
                targetUserId = effectiveTargetId.ifBlank { targetUserId },
                targetUsername = userName
            )
        )
    }

    // Tell notification engine this chat is currently open on screen
    DisposableEffect(effectiveTargetId) {
        MessageNotificationHelper.activeOpenChatTargetId = effectiveTargetId
        if (effectiveTargetId.isNotBlank()) {
            MessageNotificationHelper.markConversationReadLocally(context, effectiveTargetId, System.currentTimeMillis())
        }
        onDispose {
            if (MessageNotificationHelper.activeOpenChatTargetId.equals(effectiveTargetId, ignoreCase = true)) {
                MessageNotificationHelper.activeOpenChatTargetId = ""
            }
        }
    }

    // Auto-clear remote typing indicator after 4s if no follow-up event arrives
    LaunchedEffect(isRemoteTyping) {
        if (isRemoteTyping) {
            delay(4000)
            isRemoteTyping = false
        }
    }

    // Real-time WebSocket connection for instant messages, typing, and presence
    DisposableEffect(convId, effectiveTargetId) {
        if (effectiveTargetId.isNotEmpty()) {
            CloudflareClient.connectWebSocket(
                context,
                convId,
                object : CloudflareClient.WebSocketMessageListener {
                    override fun onMessageReceived(message: com.almahala.netplay.model.ChatMessage) {
                        isRemoteTyping = false
                        val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(message.createdAt))
                        val isCallType = message.type in listOf("audio_call", "video_call", "call", "call_init")
                        val callAgeMs = CloudflareClient.estimatedServerNowMs() - message.createdAt
                        val callRoomCandidate = message.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }
                        if (isCallType && !message.isMe &&
                            !CloudflareClient.isSelfUserIdentifier(context, message.senderId, null) &&
                            !CloudflareClient.isSelfUserIdentifier(context, effectiveTargetId, resolvedDisplayName) &&
                            !CallActivity.isCallActive &&
                            CallSignalingManager.currentSession == null &&
                            CallSignalingManager.currentSession?.roomId != callRoomCandidate &&
                            CallSignalingManager.globalIncomingCall?.callRoomId != callRoomCandidate &&
                            (callAgeMs < 35_000L) &&
                            !CallSignalingManager.isCallDismissed(message.id) &&
                            !CallSignalingManager.isCallDismissed(callRoomCandidate)
                        ) {
                            val isVid = message.type == "video_call" || message.content.contains("فيديو")
                            CallSignalingManager.presentIncomingCallFromChat(
                                context,
                                IncomingCallData(
                                    callerId = effectiveTargetId,
                                    callerName = resolvedDisplayName,
                                    callerAvatar = resolvedAvatar,
                                    callRoomId = callRoomCandidate,
                                    isVideo = isVid,
                                    timestamp = message.createdAt
                                )
                            )
                        } else if (message.type == "call_ended" || message.type == "call_declined") {
                            if (message.mediaUrl.isNotBlank()) {
                                CallSignalingManager.markIncomingHandledFromRemote(context, message.mediaUrl)
                            }
                            return
                        } else if (message.type == "call_accepted") {
                            if (message.mediaUrl.isNotBlank() && CallSignalingManager.globalIncomingCall?.callRoomId == message.mediaUrl) {
                                CallSignalingManager.globalIncomingCall = null
                                CallSignalingManager.stopAllSounds(context)
                                CallSignalingManager.dismissCallNotification(context)
                            }
                            return
                        }

                        val normalizedMsgType = message.type.trim().lowercase()
                        if (normalizedMsgType in setOf("typing", "presence", "ping", "pong", "system", "read_receipt", "delivered_receipt")) return
                        if ((normalizedMsgType.isEmpty() || normalizedMsgType == "text") && message.content.isBlank()) return

                        val content = when (normalizedMsgType) {
                            "image" -> MessageContent.Photo(listOf(message.mediaUrl.ifBlank { message.content }))
                            "call", "audio_call" -> MessageContent.Call(
                                message.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" },
                                isVideo = false,
                                statusText = message.content.ifBlank { "مكالمة صوتية" }
                            )
                            "video_call" -> MessageContent.Call(
                                message.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" },
                                isVideo = true,
                                statusText = message.content.ifBlank { "مكالمة فيديو" }
                            )
                            "call_init" -> {
                                val isVid = message.content.contains("فيديو")
                                MessageContent.Call(
                                    message.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" },
                                    isVideo = isVid,
                                    statusText = message.content.ifBlank { if (isVid) "مكالمة فيديو" else "مكالمة صوتية" }
                                )
                            }
                            "file", "audio", "video" -> MessageContent.Document(
                                name = message.fileName.ifEmpty { message.content.ifBlank { if (normalizedMsgType == "audio") "رسالة صوتية" else "ملف" } },
                                size = if (normalizedMsgType == "audio") (if (message.duration > 0) "${message.duration} ثانية" else "رسالة صوتية") else "ملف",
                                type = normalizedMsgType,
                                mediaUrl = message.mediaUrl,
                                durationSec = message.duration
                            )
                            else -> MessageContent.Text(message.content.trim())
                        }
                        if (message.type == "image" && message.mediaUrl.isNotBlank()) {
                            ensureMediaCachedLocally(context, message.mediaUrl, message.id)
                        }
                        val uiMsg = Message(
                            id = message.id,
                            content = content,
                            timestamp = timeStr,
                            isOutgoing = message.isMe,
                            status = if (message.isMe) {
                                if (isTargetOnline) MessageStatus.DELIVERED else MessageStatus.SENT
                            } else MessageStatus.READ,
                            timestampMs = message.createdAt,
                            clientMessageId = message.id,
                            replyToId = message.replyToId,
                            replyToSender = message.replyToSender,
                            replyToText = message.replyToText,
                            replyToType = message.replyToType.ifBlank { "TEXT" },
                            isEdited = message.isEdited
                        )
                        val exists = messages.any { it.id == uiMsg.id || it.clientMessageId == uiMsg.clientMessageId }
                        if (!exists && !CloudflareClient.isMessageDeletedOrCleared(context, convId, uiMsg.id, uiMsg.timestampMs)) {
                            messages = (messages + uiMsg).sortedBy { it.timestampMs }
                            CloudflareClient.saveLocalChatMessage(
                                context,
                                convId,
                                CloudflareClient.ChatMessageItem(
                                    id = message.id,
                                    conversationId = convId,
                                    senderId = message.senderId,
                                    receiverId = message.receiverId,
                                    type = message.type,
                                    content = message.content,
                                    mediaUrl = message.mediaUrl,
                                    fileName = message.fileName,
                                    createdAt = message.createdAt,
                                    isOutgoing = message.isMe,
                                    duration = message.duration,
                                    msgStatus = if (message.isMe) (if (isTargetOnline) "delivered" else "sent") else "read",
                                    isRead = !message.isMe,
                                    isDelivered = true,
                                    replyToId = message.replyToId,
                                    replyToSender = message.replyToSender,
                                    replyToText = message.replyToText,
                                    replyToType = message.replyToType,
                                    isEdited = message.isEdited
                                )
                            )
                        }
                        if (!message.isMe) {
                            MessageNotificationHelper.markConversationReadLocally(context, effectiveTargetId, message.createdAt)
                            CloudflareClient.sendReadReceipt(context, message.createdAt)
                            lastReadReceiptSentAt = maxOf(lastReadReceiptSentAt, message.createdAt)
                        }
                    }

                    override fun onTypingReceived(username: String, isTyping: Boolean) {
                        if (!username.equals(myUsername, ignoreCase = true)) {
                            isRemoteTyping = isTyping
                        }
                    }

                    override fun onPresenceReceived(userId: String, username: String, status: String) {
                        if (userId == effectiveTargetId || userId == targetUserId ||
                            username.equals(resolvedDisplayName, ignoreCase = true) ||
                            username.equals(userName, ignoreCase = true)
                        ) {
                            if (status == "online") {
                                isTargetOnline = true
                                targetLastSeenMs = System.currentTimeMillis()
                                messages = messages.map { m ->
                                    if (m.isOutgoing && m.status == MessageStatus.SENT) {
                                        m.copy(status = MessageStatus.DELIVERED)
                                    } else m
                                }
                            } else {
                                CloudflareClient.checkUserOnline(context, effectiveTargetId.ifBlank { targetUserId }) { online ->
                                    isTargetOnline = online
                                }
                            }
                        }
                    }

                    override fun onReadReceiptReceived(senderId: String, upToTimestamp: Long) {
                        if (!senderId.equals(myId, ignoreCase = true)) {
                            messages = messages.map { m ->
                                if (m.isOutgoing && m.timestampMs <= upToTimestamp &&
                                    (m.status == MessageStatus.SENT || m.status == MessageStatus.DELIVERED || m.status == MessageStatus.SENDING)
                                ) {
                                    m.copy(status = MessageStatus.READ)
                                } else m
                            }
                        }
                    }

                    override fun onDeliveredReceiptReceived(senderId: String, messageId: String) {
                        if (!senderId.equals(myId, ignoreCase = true)) {
                            messages = messages.map { m ->
                                if (m.isOutgoing && (m.id == messageId || m.clientMessageId == messageId) &&
                                    (m.status == MessageStatus.SENT || m.status == MessageStatus.SENDING)
                                ) {
                                    m.copy(status = MessageStatus.DELIVERED)
                                } else m
                            }
                        }
                    }

                    override fun onMessageEdited(messageId: String, newContent: String) {
                        messages = messages.map { m ->
                            if (m.id == messageId || m.clientMessageId == messageId) {
                                m.copy(content = MessageContent.Text(newContent), isEdited = true)
                            } else m
                        }
                        val updatedLocal = CloudflareClient.getLocalChatMessages(context, convId).map {
                            if (it.id == messageId) it.copy(content = newContent, isEdited = true) else it
                        }
                        CloudflareClient.saveLocalChatMessages(context, convId, updatedLocal)
                    }

                    override fun onMessagesDeleted(messageIds: List<String>) {
                        val idSet = messageIds.toSet()
                        CloudflareClient.addDeletedMessageIdsLocally(context, messageIds)
                        messages = messages.filterNot { idSet.contains(it.id) || idSet.contains(it.clientMessageId) }
                        val remaining = CloudflareClient.getLocalChatMessages(context, convId).filterNot { idSet.contains(it.id) }
                        CloudflareClient.saveLocalChatMessages(context, convId, remaining)
                    }
                }
            )
            val latestTs = messages.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
            CloudflareClient.sendReadReceipt(context, latestTs)
        }
        onDispose {
            CloudflareClient.disconnectWebSocket()
        }
    }

    // Live presence & peer screenshot protection polling
    DisposableEffect(Unit) {
        onDispose {
            com.almahala.netplay.AppSettingsManager.setPeerChatProtection(context, false)
        }
    }

    LaunchedEffect(effectiveTargetId) {
        if (effectiveTargetId.isNotEmpty()) {
            val cachedPreventChat = CloudflareClient.getCachedPeerPreventChatScreenshot(effectiveTargetId)
            com.almahala.netplay.AppSettingsManager.setPeerChatProtection(context, cachedPreventChat)
            while (isActive) {
                CloudflareClient.checkUserOnline(context, effectiveTargetId) { online ->
                    isTargetOnline = online
                    val cachedSeen = CloudflareClient.getCachedLastSeenMs(effectiveTargetId)
                    if (cachedSeen > 0L) targetLastSeenMs = cachedSeen
                }
                CloudflareClient.fetchUserPrivacyProtection(context, effectiveTargetId) { preventChat, _ ->
                    com.almahala.netplay.AppSettingsManager.setPeerChatProtection(context, preventChat)
                }
                delay(4000)
            }
        }
    }

    // Resolve canonical target user ID, human display name, avatar, and strict presence
    LaunchedEffect(targetUserId, userName) {
        if (targetUserId.isNotBlank() || userName.isNotBlank()) {
            val localCached = CloudflareClient.getCachedUserAvatar(context, targetUserId, userName)
            if (localCached.isNotBlank() && resolvedAvatar.isBlank()) {
                resolvedAvatar = localCached
            }
            CloudflareClient.resolveTargetUserIdentity(context, targetUserId, userName) { rId, rName, fetchedAvatar, online ->
                if (rId.isNotBlank() && !rId.equals(effectiveTargetId, ignoreCase = true)) {
                    effectiveTargetId = rId
                }
                val cleanName = CloudflareClient.pickBestHumanName(rName, resolvedDisplayName)
                if (cleanName != "مستخدم" && !CloudflareClient.isCrypticIdentifier(cleanName)) {
                    resolvedDisplayName = cleanName
                }
                if (fetchedAvatar.isNotBlank()) {
                    resolvedAvatar = fetchedAvatar
                    CloudflareClient.ensureAvatarCachedLocally(context, fetchedAvatar, rId.ifBlank { targetUserId }, cleanName)
                }
                isTargetOnline = online
                canCommunicate = CloudflareClient.canCommunicateWithUser(
                    context = context,
                    targetUserId = rId.ifBlank { effectiveTargetId.ifBlank { targetUserId } },
                    targetUsername = rName.ifBlank { userName },
                    isTargetAdmin = CloudflareClient.isKnownAdminCached(rId) || CloudflareClient.isKnownAdminCached(rName)
                )
            }
        }
        if (targetUserId.isNotBlank() || userName.isNotBlank()) {
            CloudflareClient.getFriendsList(context) { friends ->
                val match = friends.firstOrNull {
                    (targetUserId.isNotBlank() && it.id.equals(targetUserId, ignoreCase = true)) ||
                        (effectiveTargetId.isNotBlank() && it.id.equals(effectiveTargetId, ignoreCase = true)) ||
                        (userName.isNotBlank() && (it.username.equals(userName, ignoreCase = true) || it.name.equals(userName, ignoreCase = true)))
                }
                if (match != null) {
                    if (match.id.isNotBlank() && !match.id.equals(effectiveTargetId, ignoreCase = true)) {
                        effectiveTargetId = match.id
                    }
                    val friendName = CloudflareClient.pickBestHumanName(match.name, match.username)
                    if (friendName != "مستخدم" && !CloudflareClient.isCrypticIdentifier(friendName)) {
                        resolvedDisplayName = friendName
                    }
                    isTargetOnline = match.isOnline
                }
                val norm = CloudflareClient.normalizeAvatarUrl(context, match?.avatarUrl)
                if (norm.isNotBlank()) {
                    resolvedAvatar = norm
                    CloudflareClient.ensureAvatarCachedLocally(context, norm, effectiveTargetId.ifBlank { targetUserId }, resolvedDisplayName)
                }
                canCommunicate = (match != null && !match.isBlocked) ||
                    CloudflareClient.canCommunicateWithUser(
                        context = context,
                        targetUserId = effectiveTargetId.ifBlank { targetUserId },
                        targetUsername = match?.username?.ifBlank { resolvedDisplayName } ?: userName
                    )
            }
        }
    }

    // Live bidirectional sync loop from Cloudflare and R2 (all disk lookups offloaded to IO)
    LaunchedEffect(effectiveTargetId) {
        if (effectiveTargetId.isNotEmpty()) {
            val mediaDir = File(context.filesDir, "chat_media")
            val timeFormatter = SimpleDateFormat("h:mm a", Locale.getDefault())
            var isFetchingMessages = false
            var lastFetchAttemptMs = 0L
            var lastServerSignature = ""

            while (isActive) {
                val nowMs = System.currentTimeMillis()
                if (!isFetchingMessages || (nowMs - lastFetchAttemptMs > 8000L)) {
                    isFetchingMessages = true
                    lastFetchAttemptMs = nowMs
                    CloudflareClient.fetchCloudflareMessages(context, effectiveTargetId) { loaded ->
                        if (loaded.isEmpty()) {
                            lastServerSignature = "empty"
                            val preserved = messages.filter { curr ->
                                !CloudflareClient.isMessageDeletedOrCleared(context, convId, curr.id, curr.timestampMs) &&
                                    !CloudflareClient.isMessageDeletedOrCleared(context, convId, curr.clientMessageId, curr.timestampMs)
                            }
                            if (messages != preserved) {
                                messages = preserved
                            }
                            isFetchingMessages = false
                            return@fetchCloudflareMessages
                        }
                        val sig = "${loaded.size}_${loaded.lastOrNull()?.id}_${loaded.lastOrNull()?.createdAt}_${loaded.count { it.msgStatus == "failed" }}_${loaded.count { it.isRead || it.msgStatus == "read" }}_${loaded.count { it.msgStatus == "delivered" }}_${loaded.count { it.isEdited }}_${loaded.sumOf { it.content.hashCode() }}"
                        val hasSendingConfirmed = messages.any { curr ->
                            curr.isOutgoing && curr.status == MessageStatus.SENDING && loaded.any { lm ->
                                (lm.id == curr.id || lm.id == curr.clientMessageId) && lm.msgStatus != "failed"
                            }
                        }
                        if (!hasSendingConfirmed && sig == lastServerSignature && messages.isNotEmpty()) {
                            isFetchingMessages = false
                            return@fetchCloudflareMessages
                        }
                        lastServerSignature = sig
                        val snapshotMessages = messages
                        coroutineScope.launch(Dispatchers.IO) {
                            try {
                                val currentPhotoMap = snapshotMessages.associate { curr ->
                                    curr.id to (curr.content as? MessageContent.Photo)?.urls?.firstOrNull()
                                }
                                val mapped = loaded.mapNotNull { m ->
                                    val mType = m.type.trim().lowercase()
                                    if (mType in setOf("call_ended", "call_declined", "call_accepted", "typing", "presence", "ping", "pong", "system")) return@mapNotNull null
                                    if ((mType.isEmpty() || mType == "text") && m.content.isBlank()) return@mapNotNull null
                                    val existingLocal = currentPhotoMap[m.id]
                                    val cachedLocalPath = ChatMediaCache.get(context, m.id)
                                        ?: ChatMediaCache.get(context, m.mediaUrl)
                                        ?: ChatMediaCache.get(context, m.fileName)

                                    val localFileCandidate = File(mediaDir, "img_${m.id}")
                                    val localFileCandidate2 = if (m.fileName.isNotEmpty()) File(mediaDir, "img_${m.id}_${m.fileName}") else null
                                    val localFileCandidate3 = if (m.fileName.isNotEmpty()) File(mediaDir, m.fileName) else null

                                    val localPath = when {
                                        !existingLocal.isNullOrEmpty() && (existingLocal.startsWith("/") || existingLocal.startsWith("file://") || existingLocal.startsWith("content://")) -> existingLocal
                                        !cachedLocalPath.isNullOrEmpty() && File(cachedLocalPath).exists() -> cachedLocalPath
                                        localFileCandidate.exists() && localFileCandidate.length() > 0 -> localFileCandidate.absolutePath
                                        localFileCandidate2 != null && localFileCandidate2.exists() && localFileCandidate2.length() > 0 -> localFileCandidate2.absolutePath
                                        localFileCandidate3 != null && localFileCandidate3.exists() && localFileCandidate3.length() > 0 -> localFileCandidate3.absolutePath
                                        else -> m.mediaUrl.ifEmpty { m.content }
                                    }
                                    val content = when (mType) {
                                        "image" -> MessageContent.Photo(listOf(localPath))
                                        "call", "audio_call" -> MessageContent.Call(m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }, isVideo = false, statusText = m.content.ifBlank { "مكالمة صوتية" })
                                        "video_call" -> MessageContent.Call(m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }, isVideo = true, statusText = m.content.ifBlank { "مكالمة فيديو" })
                                        "call_init" -> {
                                            val isVid = m.content.contains("فيديو")
                                            MessageContent.Call(m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }, isVideo = isVid, statusText = m.content.ifBlank { if (isVid) "مكالمة فيديو" else "مكالمة صوتية" })
                                        }
                                        "file", "audio", "video" -> MessageContent.Document(
                                            name = m.fileName.ifEmpty { m.content.ifBlank { if (mType == "audio") "رسالة صوتية" else "ملف" } },
                                            size = if (mType == "audio") (if (m.duration > 0) "${m.duration} ثانية" else "رسالة صوتية") else "ملف",
                                            type = mType,
                                            mediaUrl = localPath.ifBlank { m.mediaUrl },
                                            durationSec = m.duration
                                        )
                                        else -> MessageContent.Text(m.content.trim())
                                    }
                                    val time = timeFormatter.format(Date(m.createdAt))
                                    val msgStatus = when (m.msgStatus) {
                                        "failed" -> MessageStatus.FAILED
                                        "sending" -> MessageStatus.SENDING
                                        "read" -> MessageStatus.READ
                                        "delivered" -> MessageStatus.DELIVERED
                                        "sent" -> MessageStatus.SENT
                                        else -> if (m.isRead) MessageStatus.READ else if (m.isDelivered) MessageStatus.DELIVERED else MessageStatus.SENT
                                    }
                                    Message(
                                        id = m.id,
                                        content = content,
                                        timestamp = time,
                                        isOutgoing = m.isOutgoing,
                                        status = msgStatus,
                                        timestampMs = m.createdAt,
                                        clientMessageId = m.id,
                                        replyToId = m.replyToId,
                                        replyToSender = m.replyToSender,
                                        replyToText = m.replyToText,
                                        replyToType = m.replyToType.ifBlank { "TEXT" },
                                        isEdited = m.isEdited
                                    )
                                }

                                withContext(Dispatchers.Main) {
                                    // Send real-time WebSocket read receipt when new incoming messages appear while chat is open
                                    val maxIncomingTs = loaded.filter { !it.isOutgoing }.maxOfOrNull { it.createdAt } ?: 0L
                                    if (maxIncomingTs > lastReadReceiptSentAt) {
                                        lastReadReceiptSentAt = maxIncomingTs
                                        CloudflareClient.sendReadReceipt(context, maxIncomingTs)
                                        MessageNotificationHelper.markConversationReadLocally(context, effectiveTargetId, maxIncomingTs)
                                    }
                                    val freshLastSeen = CloudflareClient.getCachedLastSeenMs(effectiveTargetId)
                                    if (freshLastSeen > 0L) targetLastSeenMs = freshLastSeen

                                    // Check for recent incoming call signals & surface via global ringer controller
                                    if (!CallActivity.isCallActive && CallSignalingManager.currentSession == null) {
                                        val estNow = CloudflareClient.estimatedServerNowMs()
                                        val endedOrHandledRooms = loaded
                                            .filter { it.type == "call_ended" || it.type == "call_declined" || it.type == "call_accepted" }
                                            .mapNotNull { it.mediaUrl.takeIf { u -> u.isNotBlank() } }
                                            .toSet()
                                        val incomingCallMsg = loaded.lastOrNull { m ->
                                            val candidateRoom = m.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }
                                            (m.type == "audio_call" || m.type == "video_call" || m.type == "call" || m.type == "call_init") &&
                                            !m.isOutgoing &&
                                            !CloudflareClient.isSelfUserIdentifier(context, m.senderId, null) &&
                                            !CloudflareClient.isSelfUserIdentifier(context, effectiveTargetId, resolvedDisplayName) &&
                                            CallSignalingManager.currentSession?.roomId != candidateRoom &&
                                            CallSignalingManager.globalIncomingCall?.callRoomId != candidateRoom &&
                                            (estNow - m.createdAt < 35_000L) &&
                                            !endedOrHandledRooms.contains(candidateRoom) &&
                                            !CallSignalingManager.isCallDismissed(m.id) &&
                                            !CallSignalingManager.isCallDismissed(candidateRoom)
                                        }
                                        if (incomingCallMsg != null) {
                                            val isVid = incomingCallMsg.type == "video_call" || incomingCallMsg.content.contains("فيديو")
                                            val callRoom = incomingCallMsg.mediaUrl.ifBlank { "call_${listOf(myId, effectiveTargetId).sorted().joinToString("_")}" }
                                            CallSignalingManager.presentIncomingCallFromChat(
                                                context,
                                                IncomingCallData(
                                                    callerId = effectiveTargetId,
                                                    callerName = resolvedDisplayName,
                                                    callerAvatar = resolvedAvatar,
                                                    callRoomId = callRoom,
                                                    isVideo = isVid,
                                                    timestamp = incomingCallMsg.createdAt
                                                )
                                            )
                                        }
                                    }

                                    val loadedIds = mapped.map { it.id }.toSet()
                                    val loadedClientIds = mapped.map { it.clientMessageId }.toSet()
                                    val preservedLocal = messages.filter { curr ->
                                        !loadedIds.contains(curr.id) &&
                                            !loadedClientIds.contains(curr.clientMessageId) &&
                                            !CloudflareClient.isMessageDeletedOrCleared(context, convId, curr.id, curr.timestampMs) &&
                                            !CloudflareClient.isMessageDeletedOrCleared(context, convId, curr.clientMessageId, curr.timestampMs)
                                    }
                                    val existingById = messages.associateBy { it.clientMessageId.ifEmpty { it.id } }
                                    val newMerged = (mapped + preservedLocal)
                                        .distinctBy { it.clientMessageId.ifEmpty { it.id } }
                                        .map { item ->
                                            val prevItem = existingById[item.clientMessageId.ifEmpty { item.id }]
                                            if (prevItem != null && prevItem.status == MessageStatus.READ && item.status != MessageStatus.FAILED) {
                                                item.copy(status = MessageStatus.READ)
                                            } else {
                                                item
                                            }
                                        }
                                        .sortedBy { it.timestampMs }

                                    if (newMerged.size != messages.size ||
                                        newMerged.map { Triple(it.id, it.status, (it.content as? MessageContent.Text)?.text to it.isEdited) } !=
                                        messages.map { Triple(it.id, it.status, (it.content as? MessageContent.Text)?.text to it.isEdited) }
                                    ) {
                                        messages = newMerged
                                    }
                                }
                            } finally {
                                isFetchingMessages = false
                            }
                        }
                    }
                }
                delay(2500)
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            if (isFirstLoad) {
                listState.scrollToItem(messages.size - 1)
                isFirstLoad = false
            } else {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (lastVisible >= messages.size - 3) {
                    listState.animateScrollToItem(messages.size - 1)
                }
            }
        }
    }

    LaunchedEffect(imeBottom) {
        if (imeBottom > 0 && messages.isNotEmpty()) {
            listState.scrollToItem(messages.size - 1)
        }
    }

    // Photo viewer dialog is rendered cleanly below sendOrRetryText so reply sending works directly.

    // Story Viewer Dialog
    if (showStoryDialog && activeStoryToView != null) {
        StoryViewerDialog(
            story = activeStoryToView!!,
            onDismiss = {
                showStoryDialog = false
                activeStoryToView = null
            }
        )
    }

    // Notice when contact has no uploaded story
    if (showNoStoryNotice) {
        AlertDialog(
            onDismissRequest = { showNoStoryNotice = false },
            properties = DialogProperties(
                securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
            ),
            confirmButton = {
                Button(
                    onClick = {
                        showNoStoryNotice = false
                        onOpenProfile(effectiveTargetId.ifBlank { targetUserId }, resolvedDisplayName)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("عرض الحساب", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoStoryNotice = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            },
            title = {
                Text(
                    text = "الحالة اليومية",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
            },
            text = {
                Text(
                    text = "المستخدم $resolvedDisplayName لم يقم بنشر أي حالة جديدة خلال الـ 24 ساعة الماضية.",
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF64748B),
                    fontSize = 14.sp
                )
            },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp)
        )
    }

    fun sendOrRetryText(text: String, retryMsgId: String? = null) {
        if (!canCommunicate) {
            Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val now = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val nowMs = CloudflareClient.estimatedServerNowMs()
        val clientMsgId = retryMsgId ?: "msg_${nowMs}_${java.util.UUID.randomUUID().toString().take(8)}"
        val receiverTarget = effectiveTargetId.ifBlank { targetUserId }.ifBlank { userName }.trim()

        val activeReply = if (retryMsgId == null) replyingToMessage else null
        val existingReplyMsg = if (retryMsgId != null) messages.firstOrNull { it.clientMessageId == clientMsgId || it.id == clientMsgId } else null
        val rId = activeReply?.let { it.id.ifBlank { it.clientMessageId } } ?: existingReplyMsg?.replyToId.orEmpty()
        val rSender = if (activeReply != null) (if (activeReply.isOutgoing) "أنت" else resolvedDisplayName) else existingReplyMsg?.replyToSender.orEmpty()
        val (rText, rType) = if (activeReply != null) summarizeMessageForReplyOrShare(activeReply) else (existingReplyMsg?.replyToText.orEmpty() to existingReplyMsg?.replyToType.orEmpty())
        if (retryMsgId == null && activeReply != null) {
            replyingToMessage = null
        }

        if (retryMsgId == null) {
            val localMsg = Message(
                id = clientMsgId,
                content = MessageContent.Text(cleanText),
                timestamp = now,
                isOutgoing = true,
                status = MessageStatus.SENDING,
                timestampMs = nowMs,
                clientMessageId = clientMsgId,
                replyToId = rId,
                replyToSender = rSender,
                replyToText = rText,
                replyToType = rType.ifBlank { "TEXT" }
            )
            messages = (messages + localMsg).sortedBy { it.timestampMs }
        } else {
            messages = messages.map { m ->
                if (m.clientMessageId == clientMsgId || m.id == clientMsgId) {
                    m.copy(status = MessageStatus.SENDING)
                } else m
            }
        }

        if (receiverTarget.isNotEmpty()) {
            CloudflareClient.updateLocalConversation(context, receiverTarget, resolvedDisplayName, resolvedAvatar, cleanText, nowMs)
            CloudflareClient.sendCloudflareMessage(
                context = context,
                receiverId = receiverTarget,
                text = cleanText,
                type = "text",
                messageId = clientMsgId,
                replyToId = rId,
                replyToSender = rSender,
                replyToText = rText,
                replyToType = rType.ifBlank { "TEXT" }
            ) { success, confirmedItem ->
                val resolvedStatus = when {
                    !success -> MessageStatus.FAILED
                    confirmedItem?.msgStatus == "delivered" || isTargetOnline -> MessageStatus.DELIVERED
                    else -> MessageStatus.SENT
                }
                messages = messages.map { m ->
                    if (m.clientMessageId == clientMsgId || m.id == clientMsgId) {
                        val nextTs = if (success && confirmedItem != null && confirmedItem.createdAt > 0L) confirmedItem.createdAt else m.timestampMs
                        if (m.status == MessageStatus.READ && success) m.copy(timestampMs = nextTs) else m.copy(status = resolvedStatus, timestampMs = nextTs)
                    } else m
                }
                if (!success) {
                    Toast.makeText(context, "تعذر إرسال الرسالة، اضغط لإعادة المحاولة", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            messages = messages.map { m ->
                if (m.clientMessageId == clientMsgId || m.id == clientMsgId) m.copy(status = MessageStatus.FAILED) else m
            }
            Toast.makeText(context, "تعذر تحديد المستلم", Toast.LENGTH_SHORT).show()
        }
    }

    // Full screen interactive photo viewer dialog
    if (activePhotoViewer != null) {
        val photoData = activePhotoViewer!!
        FullscreenPhotoViewerDialog(
            data = photoData,
            onDismiss = { activePhotoViewer = null },
            onSave = {
                saveImageToGallery(context, resolveMediaUrl(context, photoData.url)) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onShare = {
                shareImageContent(context, resolveMediaUrl(context, photoData.url))
            },
            onDelete = {
                val msgIdToDelete = photoData.messageId
                messages = messages.filterNot { it.id == msgIdToDelete || it.clientMessageId == msgIdToDelete }
                CloudflareClient.deleteCloudflareMessages(
                    context = context,
                    messageIds = listOf(msgIdToDelete),
                    convId = convId,
                    targetUserId = effectiveTargetId.ifBlank { targetUserId },
                    scope = "everyone"
                )
                activePhotoViewer = null
                Toast.makeText(context, "تم حذف الصورة نهائياً من المحادثة", Toast.LENGTH_SHORT).show()
            },
            onSendReply = { replyText ->
                sendOrRetryText(replyText)
            }
        )
    }

    // Long-press Message Context Menu (Delete for me / Delete for everyone / Clear entire conversation)
    activeContextMessage?.let { ctxMsg ->
        val previewTxt = when (val c = ctxMsg.content) {
            is MessageContent.Text -> c.text
            is MessageContent.Photo -> "صورة"
            is MessageContent.Document -> c.name
            is MessageContent.Location -> c.address
            is MessageContent.Call -> c.statusText
            is MessageContent.Snap -> "رسالة مؤقتة"
        }
        MessageContextMenuSheet(
            messageText = previewTxt,
            isOutgoing = ctxMsg.isOutgoing,
            onDeleteForMe = {
                val delId = ctxMsg.id.ifBlank { ctxMsg.clientMessageId }
                messages = messages.filterNot { it.id == ctxMsg.id || it.clientMessageId == ctxMsg.clientMessageId }
                CloudflareClient.deleteCloudflareMessages(
                    context = context,
                    messageIds = listOf(delId),
                    convId = convId,
                    targetUserId = effectiveTargetId.ifBlank { targetUserId },
                    scope = "me"
                )
                Toast.makeText(context, "تم حذف الرسالة لديك", Toast.LENGTH_SHORT).show()
            },
            onDeleteForEveryone = {
                val delId = ctxMsg.id.ifBlank { ctxMsg.clientMessageId }
                messages = messages.filterNot { it.id == ctxMsg.id || it.clientMessageId == ctxMsg.clientMessageId }
                CloudflareClient.deleteCloudflareMessages(
                    context = context,
                    messageIds = listOf(delId),
                    convId = convId,
                    targetUserId = effectiveTargetId.ifBlank { targetUserId },
                    scope = "everyone"
                )
                Toast.makeText(context, "تم حذف الرسالة للجميع نهائياً", Toast.LENGTH_SHORT).show()
            },
            onClearAllMessages = {
                messages = emptyList()
                CloudflareClient.deleteCloudflareConversation(
                    context = context,
                    otherUserId = effectiveTargetId.ifBlank { targetUserId },
                    clearMessages = true,
                    deleteConversation = false,
                    scope = "everyone"
                )
                Toast.makeText(context, "تم مسح جميع رسائل المحادثة نهائياً", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { activeContextMessage = null }
        )
    }

    // Multi-select Delete Dialog (Delete for me / Delete for everyone)
    if (showMultiDeleteDialog && selectedMessageIds.isNotEmpty()) {
        val selectedMsgs = messages.filter { selectedMessageIds.contains(it.clientMessageId.ifEmpty { it.id }) }
        val allOutgoing = selectedMsgs.isNotEmpty() && selectedMsgs.all { it.isOutgoing }
        AlertDialog(
            onDismissRequest = { showMultiDeleteDialog = false },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    text = if (selectedMsgs.size == 1) "حذف الرسالة" else "حذف ${selectedMsgs.size} رسائل",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A),
                    fontSize = 17.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (allOutgoing) {
                        Button(
                            onClick = {
                                val delIds = selectedMsgs.map { it.id.ifBlank { it.clientMessageId } }.distinct()
                                messages = messages.filterNot { selectedMessageIds.contains(it.clientMessageId.ifEmpty { it.id }) }
                                selectedMessageIds = emptySet()
                                showMultiDeleteDialog = false
                                CloudflareClient.deleteCloudflareMessages(
                                    context = context,
                                    messageIds = delIds,
                                    convId = convId,
                                    targetUserId = effectiveTargetId.ifBlank { targetUserId },
                                    scope = "everyone"
                                )
                                CloudflareClient.sendWebSocketDeleteMessages(delIds)
                                Toast.makeText(context, "تم الحذف لدى الجميع", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("حذف لدى الجميع", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val delIds = selectedMsgs.map { it.id.ifBlank { it.clientMessageId } }.distinct()
                            messages = messages.filterNot { selectedMessageIds.contains(it.clientMessageId.ifEmpty { it.id }) }
                            selectedMessageIds = emptySet()
                            showMultiDeleteDialog = false
                            CloudflareClient.deleteCloudflareMessages(
                                context = context,
                                messageIds = delIds,
                                convId = convId,
                                targetUserId = effectiveTargetId.ifBlank { targetUserId },
                                scope = "me"
                            )
                            Toast.makeText(context, "تم الحذف لديك", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("حذف لدي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMultiDeleteDialog = false }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            }
        )
    }

    fun toggleMessageSelection(msg: Message) {
        val key = msg.clientMessageId.ifEmpty { msg.id }
        selectedMessageIds = if (selectedMessageIds.contains(key)) {
            selectedMessageIds - key
        } else {
            selectedMessageIds + key
        }
    }

    fun scrollToMessageById(targetId: String) {
        if (targetId.isBlank()) return
        val targetIdx = messages.indexOfFirst { it.id == targetId || it.clientMessageId == targetId }
        if (targetIdx >= 0) {
            coroutineScope.launch { listState.animateScrollToItem(targetIdx) }
        } else {
            Toast.makeText(context, "الرسالة الأصلية غير متوفرة", Toast.LENGTH_SHORT).show()
        }
    }

    val chatTokens = appTokens()
    BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (chatTokens.isBlueGlass) Color.Transparent else chatTokens.background)
    ) {
        // 1. TOP BAR OR WHATSAPP-STYLE MULTI-SELECT HORIZONTAL BAR
        if (isSelectionMode) {
            val selectedMsgs = messages.filter { selectedMessageIds.contains(it.clientMessageId.ifEmpty { it.id }) }
            val singleMsg = selectedMsgs.singleOrNull()
            val canEdit = singleMsg != null && singleMsg.isOutgoing && singleMsg.content is MessageContent.Text
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (chatTokens.isBlueGlass) Color(0xEBF2F8FF) else chatTokens.primarySoft)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { selectedMessageIds = emptySet() },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إلغاء التحديد",
                            tint = chatTokens.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = "${selectedMsgs.size}",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = chatTokens.primary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (singleMsg != null) {
                        IconButton(
                            onClick = {
                                editingMessage = null
                                replyingToMessage = singleMsg
                                selectedMessageIds = emptySet()
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Reply,
                                contentDescription = "رد",
                                tint = chatTokens.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    if (canEdit && singleMsg != null) {
                        IconButton(
                            onClick = {
                                replyingToMessage = null
                                editingMessage = singleMsg
                                selectedMessageIds = emptySet()
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "تعديل",
                                tint = chatTokens.primary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            val shareText = selectedMsgs.joinToString("\n") { m ->
                                when (val c = m.content) {
                                    is MessageContent.Text -> c.text
                                    is MessageContent.Photo -> c.urls.firstOrNull() ?: "صورة"
                                    is MessageContent.Document -> c.mediaUrl.ifBlank { c.name }
                                    is MessageContent.Location -> c.address
                                    is MessageContent.Call -> c.statusText
                                    is MessageContent.Snap -> "رسالة مؤقتة"
                                }
                            }
                            if (shareText.isNotBlank()) {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "مشاركة عبر"))
                            }
                            selectedMessageIds = emptySet()
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "مشاركة",
                            tint = chatTokens.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(
                        onClick = { showMultiDeleteDialog = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "حذف",
                            tint = Color(0xFFDC2626),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.7.dp, color = chatTokens.border)
            }
        } else {
            ChatTopBar(
                targetUserId = effectiveTargetId,
                userName = resolvedDisplayName,
                isOnline = isTargetOnline,
                lastSeenMs = targetLastSeenMs,
                isTyping = isTyping || isRemoteTyping,
                avatarUrl = resolvedAvatar,
                canCommunicate = canCommunicate,
                onAvatarClick = {
                    val story = StoryManager.getStoryForUser(context, effectiveTargetId, resolvedDisplayName)
                    if (story != null) {
                        activeStoryToView = story
                        showStoryDialog = true
                    } else {
                        showNoStoryNotice = true
                    }
                },
                onNameClick = {
                    onOpenProfile(effectiveTargetId.ifBlank { targetUserId }, resolvedDisplayName)
                },
                onBack = onNavigateBack
            )
        }

        // 2. SCROLLABLE MESSAGES (Native Arabic RTL layout over soft Blue Glass wave background)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(if (chatTokens.isBlueGlass) Color.Transparent else chatTokens.background)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 10.dp)
        ) {
            items(
                items = messages.indices.toList(),
                key = { idx ->
                    val m = messages[idx]
                    m.clientMessageId.ifEmpty { m.id }
                }
            ) { idx ->
                val message = messages[idx]
                val msgKey = message.clientMessageId.ifEmpty { message.id }
                val isSelected = selectedMessageIds.contains(msgKey)
                val prevMsg = messages.getOrNull(idx - 1)
                val nextMsg = messages.getOrNull(idx + 1)

                val showDateHeader = prevMsg == null ||
                    (message.timestampMs - prevMsg.timestampMs) > 15 * 60 * 1000L ||
                    !isSameCalendarDay(prevMsg.timestampMs, message.timestampMs)

                val isFirstInGroup = prevMsg == null ||
                    prevMsg.isOutgoing != message.isOutgoing ||
                    showDateHeader ||
                    (message.timestampMs - prevMsg.timestampMs) > 3 * 60 * 1000L

                val isLastInGroup = nextMsg == null ||
                    nextMsg.isOutgoing != message.isOutgoing ||
                    (nextMsg.timestampMs - message.timestampMs) > 3 * 60 * 1000L ||
                    !isSameCalendarDay(message.timestampMs, nextMsg.timestampMs)

                if (showDateHeader) {
                    MessengerDateSeparator(timestampMs = message.timestampMs)
                } else if (isFirstInGroup) {
                    Spacer(modifier = Modifier.height(6.dp))
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) Color(0xFF2563EB).copy(alpha = 0.14f) else Color.Transparent)
                        .let { mod ->
                            if (isSelectionMode) {
                                mod.clickable { toggleMessageSelection(message) }
                            } else mod
                        }
                        .padding(vertical = if (isSelected) 2.dp else 0.dp)
                ) {
                    when (message.content) {
                        is MessageContent.Text -> if (message.content.text.isNotBlank()) TextBubble(
                            text = message.content.text,
                            timestamp = message.timestamp,
                            isOutgoing = message.isOutgoing,
                            status = message.status,
                            isFirstInGroup = isFirstInGroup,
                            isLastInGroup = isLastInGroup,
                            avatarUrl = resolvedAvatar,
                            targetUserId = effectiveTargetId,
                            userName = resolvedDisplayName,
                            isTargetOnline = isTargetOnline,
                            replyToSender = message.replyToSender,
                            replyToText = message.replyToText,
                            replyToType = message.replyToType,
                            isEdited = message.isEdited,
                            onReplyQuoteClick = {
                                val parsedStory = StoryManager.parseStoryReply(message.replyToType)
                                if (parsedStory != null) {
                                    val found = StoryManager.findStoryById(context, message.replyToId)
                                    if (found != null) {
                                        activeStoryToView = found
                                        showStoryDialog = true
                                    } else {
                                        Toast.makeText(context, "انتهت مدة هذه الحالة", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    scrollToMessageById(message.replyToId)
                                }
                            },
                            onClickOverride = if (isSelectionMode) { { toggleMessageSelection(message) } } else null,
                            onRetry = if (message.isOutgoing && message.status == MessageStatus.FAILED) {
                                { sendOrRetryText(message.content.text, message.clientMessageId.ifEmpty { message.id }) }
                            } else null,
                            onLongClick = { toggleMessageSelection(message) }
                        )
                        is MessageContent.Photo -> {
                            if (message.content.urls.size == 1) {
                                SinglePhotoBubble(
                                    url = message.content.urls.first(),
                                    timestamp = message.timestamp,
                                    isOutgoing = message.isOutgoing,
                                    status = message.status,
                                    showIncomingAvatar = !message.isOutgoing && isLastInGroup,
                                    avatarUrl = resolvedAvatar,
                                    targetUserId = effectiveTargetId,
                                    userName = resolvedDisplayName,
                                    isTargetOnline = isTargetOnline,
                                    replyToSender = message.replyToSender,
                                    replyToText = message.replyToText,
                                    replyToType = message.replyToType,
                                    onReplyQuoteClick = {
                                        val parsedStory = StoryManager.parseStoryReply(message.replyToType)
                                        if (parsedStory != null) {
                                            val found = StoryManager.findStoryById(context, message.replyToId)
                                            if (found != null) {
                                                activeStoryToView = found
                                                showStoryDialog = true
                                            } else {
                                                Toast.makeText(context, "انتهت مدة هذه الحالة", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            scrollToMessageById(message.replyToId)
                                        }
                                    },
                                    onPhotoClick = { clickedUrl ->
                                        if (isSelectionMode) {
                                            toggleMessageSelection(message)
                                        } else {
                                            activePhotoViewer = FullscreenPhotoViewerData(
                                                url = clickedUrl,
                                                messageId = message.id,
                                                timestamp = message.timestamp,
                                                isOutgoing = message.isOutgoing,
                                                senderName = if (message.isOutgoing) "أنت" else resolvedDisplayName
                                            )
                                        }
                                    },
                                    onLongClick = { toggleMessageSelection(message) }
                                )
                            } else {
                                MultiPhotoBubble(
                                    urls = message.content.urls,
                                    timestamp = message.timestamp,
                                    isOutgoing = message.isOutgoing,
                                    status = message.status,
                                    showIncomingAvatar = !message.isOutgoing && isLastInGroup,
                                    avatarUrl = resolvedAvatar,
                                    targetUserId = effectiveTargetId,
                                    userName = resolvedDisplayName,
                                    isTargetOnline = isTargetOnline,
                                    onPhotoClick = { clickedUrl ->
                                        if (isSelectionMode) {
                                            toggleMessageSelection(message)
                                        } else {
                                            activePhotoViewer = FullscreenPhotoViewerData(
                                                url = clickedUrl,
                                                messageId = message.id,
                                                timestamp = message.timestamp,
                                                isOutgoing = message.isOutgoing,
                                                senderName = if (message.isOutgoing) "أنت" else resolvedDisplayName
                                            )
                                        }
                                    },
                                    onLongClick = { toggleMessageSelection(message) }
                                )
                            }
                        }
                        is MessageContent.Document -> DocumentBubble(
                            content = message.content,
                            timestamp = message.timestamp,
                            isOutgoing = message.isOutgoing,
                            status = message.status,
                            showIncomingAvatar = !message.isOutgoing && isLastInGroup,
                            avatarUrl = resolvedAvatar,
                            targetUserId = effectiveTargetId,
                            userName = resolvedDisplayName,
                            isTargetOnline = isTargetOnline,
                            replyToSender = message.replyToSender,
                            replyToText = message.replyToText,
                            replyToType = message.replyToType,
                            onReplyQuoteClick = {
                                val parsedStory = StoryManager.parseStoryReply(message.replyToType)
                                if (parsedStory != null) {
                                    val found = StoryManager.findStoryById(context, message.replyToId)
                                    if (found != null) {
                                        activeStoryToView = found
                                        showStoryDialog = true
                                    } else {
                                        Toast.makeText(context, "انتهت مدة هذه الحالة", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    scrollToMessageById(message.replyToId)
                                }
                            },
                            onClickOverride = if (isSelectionMode) { { toggleMessageSelection(message) } } else null,
                            onLongClick = { toggleMessageSelection(message) }
                        )
                        is MessageContent.Location -> MapCardBubble(
                            content = message.content,
                            timestamp = message.timestamp,
                            isOutgoing = message.isOutgoing,
                            onClickOverride = if (isSelectionMode) { { toggleMessageSelection(message) } } else null,
                            onLongClick = { toggleMessageSelection(message) }
                        )
                        is MessageContent.Snap -> SnapMediaBubble(
                            content = message.content,
                            timestamp = message.timestamp,
                            isOutgoing = message.isOutgoing,
                            onClickOverride = if (isSelectionMode) { { toggleMessageSelection(message) } } else null,
                            onLongClick = { toggleMessageSelection(message) }
                        )
                        is MessageContent.Call -> CallBubble(
                            content = message.content,
                            timestamp = message.timestamp,
                            isOutgoing = message.isOutgoing,
                            targetUserName = resolvedDisplayName,
                            showIncomingAvatar = !message.isOutgoing && isLastInGroup,
                            avatarUrl = resolvedAvatar,
                            targetUserId = effectiveTargetId,
                            isTargetOnline = isTargetOnline,
                            onJoinCall = {
                                if (isSelectionMode) {
                                    toggleMessageSelection(message)
                                } else if (!canCommunicate) {
                                    Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                                } else if (CloudflareClient.isSelfUserIdentifier(context, effectiveTargetId, resolvedDisplayName)) {
                                    Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                                } else if (CallActivity.isCallActive || CallSignalingManager.currentSession != null) {
                                    Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                                } else {
                                    val freshRoomId = "call_${System.currentTimeMillis()}"
                                    val intent = Intent(context, CallActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                        putExtra("callID", freshRoomId)
                                        putExtra("isVideo", message.content.isVideo)
                                        putExtra("targetUserId", effectiveTargetId)
                                        putExtra("targetUserName", resolvedDisplayName)
                                        putExtra("targetUserAvatar", resolvedAvatar)
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            onClickOverride = if (isSelectionMode) { { toggleMessageSelection(message) } } else null,
                            onLongClick = { toggleMessageSelection(message) }
                        )
                    }
                }
            }
        }

        // 3. UNIFIED GLASS INPUT BAR + REPLY / EDIT BANNER (fills behind phone bottom bar)
        var lastTypingSentAt by remember { mutableLongStateOf(0L) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Transparent)
        ) {
            val activeEditMsg = editingMessage
            val activeReplyMsg = replyingToMessage
            if (activeEditMsg != null) {
                val editPreview = (activeEditMsg.content as? MessageContent.Text)?.text.orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (chatTokens.isBlueGlass) Color(0xE8EAF4FF) else chatTokens.primarySoft)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(chatTokens.primary)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "تعديل الرسالة",
                            color = chatTokens.primary,
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = editPreview,
                            color = chatTokens.textPrimary,
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { editingMessage = null },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إلغاء التعديل",
                            tint = chatTokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else if (activeReplyMsg != null) {
                val replySenderName = if (activeReplyMsg.isOutgoing) "أنت" else resolvedDisplayName
                val (replyPreviewText, _) = summarizeMessageForReplyOrShare(activeReplyMsg)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (chatTokens.isBlueGlass) Color(0xE8EEF6FF) else chatTokens.surfaceVariant)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(chatTokens.primary)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "الرد على $replySenderName",
                            color = chatTokens.primary,
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = replyPreviewText,
                            color = chatTokens.textSecondary,
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { replyingToMessage = null },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إلغاء الرد",
                            tint = chatTokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (!canCommunicate) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (chatTokens.isBlueGlass) Color(0xF0F6FAFF) else chatTokens.surface)
                        .border(0.8.dp, chatTokens.border)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "لا يمكنك المراسلة أو الاتصال قبل قبول طلب الصداقة 🤝",
                        color = Color(0xFF475569),
                        fontFamily = TajawalFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = { onOpenProfile(effectiveTargetId.ifBlank { targetUserId }, resolvedDisplayName) }
                    ) {
                        Text(
                            text = "عرض الحساب",
                            color = Color(0xFF2563EB),
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp
                        )
                    }
                }
            } else {
            ChatInputBar(
                editingSeedKey = activeEditMsg?.let { it.clientMessageId.ifEmpty { it.id } }.orEmpty(),
                editingSeedText = (activeEditMsg?.content as? MessageContent.Text)?.text.orEmpty(),
                isEditingMode = activeEditMsg != null,
                onSendText = { text ->
                    val currentEditing = editingMessage
                    if (currentEditing != null) {
                        val updatedText = text.trim()
                        if (updatedText.isNotEmpty()) {
                            val targetMsgId = currentEditing.id.ifBlank { currentEditing.clientMessageId }
                            messages = messages.map { m ->
                                if (m.id == currentEditing.id || m.clientMessageId == currentEditing.clientMessageId) {
                                    m.copy(content = MessageContent.Text(updatedText), isEdited = true)
                                } else m
                            }
                            editingMessage = null
                            CloudflareClient.editCloudflareMessage(
                                context = context,
                                messageId = targetMsgId,
                                newContent = updatedText,
                                convId = convId,
                                targetUserId = effectiveTargetId.ifBlank { targetUserId }
                            ) { ok ->
                                if (!ok) {
                                    Toast.makeText(context, "تعذر حفظ التعديل", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    } else {
                        sendOrRetryText(text)
                    }
                },
                onSendFile = { uri, mimeType ->
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@ChatInputBar
                    }
                    val receiverTarget = effectiveTargetId.ifBlank { targetUserId }.ifBlank { userName }.trim()
                    val msgType = when {
                        mimeType.startsWith("image/") -> "image"
                        mimeType.startsWith("audio/") -> "audio"
                        mimeType.startsWith("video/") -> "video"
                        else -> "file"
                    }
                    val now = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                    val nowMs = System.currentTimeMillis()
                    val msgId = "msg_${nowMs}_${(100..999).random()}"
                    val previewUrl = uri.toString()

                    val activeReplyFile = replyingToMessage
                    val rIdFile = activeReplyFile?.let { it.id.ifBlank { it.clientMessageId } }.orEmpty()
                    val rSenderFile = if (activeReplyFile != null) (if (activeReplyFile.isOutgoing) "أنت" else resolvedDisplayName) else ""
                    val (rTextFile, rTypeFile) = if (activeReplyFile != null) summarizeMessageForReplyOrShare(activeReplyFile) else ("" to "")
                    if (activeReplyFile != null) replyingToMessage = null

                    val localMsg = Message(
                        id = msgId,
                        content = when (msgType) {
                            "image" -> MessageContent.Photo(listOf(previewUrl))
                            else -> MessageContent.Document("جاري تحضير الملف...", "مرفق وسائط", msgType)
                        },
                        timestamp = now,
                        isOutgoing = true,
                        status = MessageStatus.SENDING,
                        timestampMs = nowMs,
                        clientMessageId = msgId,
                        replyToId = rIdFile,
                        replyToSender = rSenderFile,
                        replyToText = rTextFile,
                        replyToType = rTypeFile.ifBlank { "TEXT" }
                    )
                    messages = (messages + localMsg).sortedBy { it.timestampMs }

                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            var displayName = "file_$nowMs"
                            try {
                                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                    if (nameIndex != -1 && cursor.moveToFirst()) {
                                        val n = cursor.getString(nameIndex)
                                        if (!n.isNullOrBlank()) displayName = n
                                    }
                                }
                            } catch (_: Exception) {}

                            if (!displayName.contains(".")) {
                                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
                                if (!ext.isNullOrBlank()) displayName = "$displayName.$ext"
                            }

                            val fileBytes = readAndPrepareMediaBytes(context, uri, isImage = (msgType == "image"))
                            if (fileBytes == null || fileBytes.isEmpty()) {
                                withContext(Dispatchers.Main) {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                    }
                                    Toast.makeText(context, "تعذر قراءة الملف المرفق", Toast.LENGTH_SHORT).show()
                                }
                                return@launch
                            }

                            val mediaDir = File(context.filesDir, "chat_media").apply { mkdirs() }
                            val localFile = File(mediaDir, "img_${msgId}_$displayName")
                            localFile.writeBytes(fileBytes)
                            val localSavedPath = localFile.absolutePath

                            ChatMediaCache.register(context, msgId, localSavedPath)
                            ChatMediaCache.register(context, displayName, localSavedPath)
                            ChatMediaCache.register(context, "img_$msgId", localSavedPath)

                            withContext(Dispatchers.Main) {
                                messages = messages.map { m ->
                                    if (m.id == msgId) {
                                        m.copy(
                                            content = when (msgType) {
                                                "image" -> MessageContent.Photo(listOf(localSavedPath))
                                                else -> MessageContent.Document(displayName, "مرفق وسائط", msgType, mediaUrl = localSavedPath)
                                            }
                                        )
                                    } else m
                                }
                            }

                            if (receiverTarget.isEmpty()) {
                                withContext(Dispatchers.Main) {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                    }
                                    Toast.makeText(context, "تعذر تحديد المستلم", Toast.LENGTH_SHORT).show()
                                }
                                return@launch
                            }

                            val uploadMime = if (msgType == "image") "image/jpeg" else mimeType
                            CloudflareClient.uploadMediaFile(context, fileBytes, displayName, uploadMime) { success, r2Url ->
                                if (success && !r2Url.isNullOrEmpty()) {
                                    ChatMediaCache.register(context, r2Url, localSavedPath)
                                    ChatMediaCache.register(context, r2Url.substringAfterLast("/"), localSavedPath)

                                    val convPreview = if (msgType == "image") "📷 صورة" else "📎 $displayName"
                                    CloudflareClient.updateLocalConversation(context, receiverTarget, resolvedDisplayName, resolvedAvatar, convPreview, nowMs)
                                    CloudflareClient.sendCloudflareMessage(
                                        context = context,
                                        receiverId = receiverTarget,
                                        text = displayName,
                                        type = msgType,
                                        mediaUrl = r2Url,
                                        fileName = displayName,
                                        messageId = msgId,
                                        replyToId = rIdFile,
                                        replyToSender = rSenderFile,
                                        replyToText = rTextFile,
                                        replyToType = rTypeFile.ifBlank { "TEXT" }
                                    ) { sendSuccess, confirmedItem ->
                                        val nextStatus = when {
                                            !sendSuccess -> MessageStatus.FAILED
                                            confirmedItem?.msgStatus == "delivered" || isTargetOnline -> MessageStatus.DELIVERED
                                            else -> MessageStatus.SENT
                                        }
                                        messages = messages.map { m ->
                                            if (m.id == msgId) m.copy(status = nextStatus) else m
                                        }
                                        if (!sendSuccess) {
                                            Toast.makeText(context, "تعذر إرسال المرفق: خطأ في الاتصال", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                    }
                                    Toast.makeText(context, if (msgType == "image") "تعذر إرسال الصورة، حاول مرة أخرى" else "تعذر إرسال الملف، حاول مرة أخرى", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                            withContext(Dispatchers.Main) {
                                messages = messages.map { m ->
                                    if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                }
                                Toast.makeText(context, "تعذر الإرسال: فشل النقل", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                onSendEditedPhoto = { editedUri, caption, isViewTwice ->
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@ChatInputBar
                    }
                    val receiverTarget = effectiveTargetId.ifBlank { targetUserId }.ifBlank { userName }.trim()
                    val now = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                    val nowMs = System.currentTimeMillis()
                    val msgId = "msg_${nowMs}_${(100..999).random()}"
                    val displayName = "photo_${nowMs}.jpg"

                    val activeReplyPhoto = replyingToMessage
                    val rIdPhoto = activeReplyPhoto?.let { it.id.ifBlank { it.clientMessageId } }.orEmpty()
                    val rSenderPhoto = if (activeReplyPhoto != null) (if (activeReplyPhoto.isOutgoing) "أنت" else resolvedDisplayName) else ""
                    val (rTextPhoto, rTypePhoto) = if (activeReplyPhoto != null) summarizeMessageForReplyOrShare(activeReplyPhoto) else ("" to "")
                    if (activeReplyPhoto != null) replyingToMessage = null

                    val localMsg = Message(
                        id = msgId,
                        content = MessageContent.Photo(listOf(editedUri.toString())),
                        timestamp = now,
                        isOutgoing = true,
                        status = MessageStatus.SENDING,
                        timestampMs = nowMs,
                        clientMessageId = msgId,
                        replyToId = rIdPhoto,
                        replyToSender = rSenderPhoto,
                        replyToText = rTextPhoto,
                        replyToType = rTypePhoto.ifBlank { "TEXT" }
                    )
                    messages = (messages + localMsg).sortedBy { it.timestampMs }

                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            val bytes = readAndPrepareMediaBytes(context, editedUri, isImage = true)
                            if (bytes != null && bytes.isNotEmpty()) {
                                val mediaDir = File(context.filesDir, "chat_media").apply { mkdirs() }
                                val localFile = File(mediaDir, "img_${msgId}_$displayName")
                                localFile.writeBytes(bytes)
                                val localSavedPath = localFile.absolutePath

                                ChatMediaCache.register(context, msgId, localSavedPath)
                                ChatMediaCache.register(context, displayName, localSavedPath)
                                ChatMediaCache.register(context, "img_$msgId", localSavedPath)

                                withContext(Dispatchers.Main) {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(content = MessageContent.Photo(listOf(localSavedPath))) else m
                                    }
                                }

                                if (receiverTarget.isEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        messages = messages.map { m ->
                                            if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                        }
                                        Toast.makeText(context, "تعذر تحديد المستلم", Toast.LENGTH_SHORT).show()
                                    }
                                    return@launch
                                }

                                CloudflareClient.uploadMediaFile(context, bytes, displayName, "image/jpeg") { success, r2Url ->
                                    if (success && !r2Url.isNullOrEmpty()) {
                                        ChatMediaCache.register(context, r2Url, localSavedPath)
                                        ChatMediaCache.register(context, r2Url.substringAfterLast("/"), localSavedPath)

                                        CloudflareClient.updateLocalConversation(context, receiverTarget, resolvedDisplayName, resolvedAvatar, "📷 صورة", nowMs)
                                        CloudflareClient.sendCloudflareMessage(
                                            context = context,
                                            receiverId = receiverTarget,
                                            text = caption,
                                            type = "image",
                                            mediaUrl = r2Url,
                                            fileName = displayName,
                                            messageId = msgId,
                                            replyToId = rIdPhoto,
                                            replyToSender = rSenderPhoto,
                                            replyToText = rTextPhoto,
                                            replyToType = rTypePhoto.ifBlank { "TEXT" }
                                        ) { sendSuccess, confirmedItem ->
                                            val nextStatus = when {
                                                !sendSuccess -> MessageStatus.FAILED
                                                confirmedItem?.msgStatus == "delivered" || isTargetOnline -> MessageStatus.DELIVERED
                                                else -> MessageStatus.SENT
                                            }
                                            messages = messages.map { m ->
                                                if (m.id == msgId) m.copy(status = nextStatus) else m
                                            }
                                            if (!sendSuccess) {
                                                Toast.makeText(context, "تعذر إرسال الصورة: خطأ في الاتصال", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    } else {
                                        messages = messages.map { m ->
                                            if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                        }
                                        Toast.makeText(context, "تعذر رفع الصورة، حاول مرة أخرى", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                    }
                                    Toast.makeText(context, "تعذر قراءة ملف الصورة", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                            withContext(Dispatchers.Main) {
                                messages = messages.map { m ->
                                    if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                }
                                Toast.makeText(context, "تعذر الإرسال: فشل النقل", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                onSendLocation = { lat, lng, address, dist, dur ->
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@ChatInputBar
                    }
                    val receiverTarget = effectiveTargetId.ifBlank { targetUserId }.ifBlank { userName }.trim()
                    val now = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                    val msgId = "msg_${System.currentTimeMillis()}_${(100..999).random()}"
                    val locText = if (address.isNotBlank()) address else "موقع جغرافي ($lat, $lng)"
                    val localMsg = Message(
                        id = msgId,
                        content = MessageContent.Location(
                            address = locText,
                            city = if (dist.isNotBlank()) "المسافة: $dist" else "المحلة",
                            country = if (dur > 0) "الوقت التقريبي: $dur دقيقة" else "مصر"
                        ),
                        timestamp = now,
                        isOutgoing = true,
                        status = MessageStatus.DELIVERED
                    )
                    messages = messages + localMsg

                    if (receiverTarget.isNotEmpty()) {
                        CloudflareClient.sendCloudflareMessage(
                            context = context,
                            receiverId = receiverTarget,
                            text = locText,
                            type = "location",
                            mediaUrl = "geo:$lat,$lng",
                            fileName = address,
                            messageId = msgId
                        ) { _, _ -> }
                    }
                },
                onTyping = {
                    val now = System.currentTimeMillis()
                    if (now - lastTypingSentAt > 1500L && effectiveTargetId.isNotEmpty()) {
                        lastTypingSentAt = now
                        CloudflareClient.sendTyping(true)
                    }
                },
                onSendVoiceNote = { audioUri, durationSec ->
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@ChatInputBar
                    }
                    val receiverTarget = effectiveTargetId.ifBlank { targetUserId }.ifBlank { userName }.trim()
                    val now = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                    val nowMs = System.currentTimeMillis()
                    val msgId = "msg_${nowMs}_${(100..999).random()}"
                    val displayName = "voice_${durationSec}s_${nowMs}.m4a"
                    val localPath = audioUri.path ?: audioUri.toString()
                    val durLabel = String.format("%02d:%02d", durationSec / 60, durationSec % 60)

                    val activeReplyVoice = replyingToMessage
                    val rIdVoice = activeReplyVoice?.let { it.id.ifBlank { it.clientMessageId } }.orEmpty()
                    val rSenderVoice = if (activeReplyVoice != null) (if (activeReplyVoice.isOutgoing) "أنت" else resolvedDisplayName) else ""
                    val (rTextVoice, rTypeVoice) = if (activeReplyVoice != null) summarizeMessageForReplyOrShare(activeReplyVoice) else ("" to "")
                    if (activeReplyVoice != null) replyingToMessage = null

                    val localMsg = Message(
                        id = msgId,
                        content = MessageContent.Document(
                            name = "رسالة صوتية",
                            size = durLabel,
                            type = "audio",
                            mediaUrl = localPath,
                            durationSec = durationSec
                        ),
                        timestamp = now,
                        isOutgoing = true,
                        status = MessageStatus.SENDING,
                        timestampMs = nowMs,
                        clientMessageId = msgId,
                        replyToId = rIdVoice,
                        replyToSender = rSenderVoice,
                        replyToText = rTextVoice,
                        replyToType = rTypeVoice.ifBlank { "TEXT" }
                    )
                    messages = (messages + localMsg).sortedBy { it.timestampMs }

                    if (receiverTarget.isNotEmpty()) {
                        coroutineScope.launch(Dispatchers.IO) {
                            try {
                                val bytes = readRawUriBytes(context, audioUri)
                                if (bytes != null && bytes.isNotEmpty()) {
                                    val mediaDir = File(context.filesDir, "chat_media").apply { mkdirs() }
                                    val cachedAudio = File(mediaDir, displayName)
                                    cachedAudio.writeBytes(bytes)
                                    ChatMediaCache.register(context, msgId, cachedAudio.absolutePath)
                                    ChatMediaCache.register(context, displayName, cachedAudio.absolutePath)

                                    CloudflareClient.uploadMediaFile(context, bytes, displayName, "audio/mp4") { uploadOk, r2Url ->
                                        if (uploadOk && !r2Url.isNullOrEmpty()) {
                                            ChatMediaCache.register(context, r2Url, cachedAudio.absolutePath)
                                            CloudflareClient.updateLocalConversation(context, receiverTarget, resolvedDisplayName, resolvedAvatar, "🎤 رسالة صوتية ($durLabel)", nowMs)
                                            CloudflareClient.sendCloudflareMessage(
                                                context = context,
                                                receiverId = receiverTarget,
                                                text = "رسالة صوتية ($durLabel)",
                                                type = "audio",
                                                mediaUrl = r2Url,
                                                fileName = displayName,
                                                messageId = msgId,
                                                duration = durationSec,
                                                replyToId = rIdVoice,
                                                replyToSender = rSenderVoice,
                                                replyToText = rTextVoice,
                                                replyToType = rTypeVoice.ifBlank { "TEXT" }
                                            ) { sendOk, confirmedItem ->
                                                val nextStatus = when {
                                                    !sendOk -> MessageStatus.FAILED
                                                    confirmedItem?.msgStatus == "delivered" || isTargetOnline -> MessageStatus.DELIVERED
                                                    else -> MessageStatus.SENT
                                                }
                                                messages = messages.map { m ->
                                                    if (m.id == msgId) m.copy(status = nextStatus) else m
                                                }
                                                if (!sendOk) {
                                                    Toast.makeText(context, "تعذر إرسال الرسالة الصوتية", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        } else {
                                            messages = messages.map { m ->
                                                if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                            }
                                            Toast.makeText(context, "تعذر رفع الرسالة الصوتية", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    withContext(Dispatchers.Main) {
                                        messages = messages.map { m ->
                                            if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                        }
                                        Toast.makeText(context, "تعذر قراءة الملف الصوتي", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } catch (_: Exception) {
                                withContext(Dispatchers.Main) {
                                    messages = messages.map { m ->
                                        if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                                    }
                                    Toast.makeText(context, "تعذر إرسال الرسالة الصوتية", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    } else {
                        messages = messages.map { m ->
                            if (m.id == msgId) m.copy(status = MessageStatus.FAILED) else m
                        }
                        Toast.makeText(context, "تعذر تحديد المستلم", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            }
        }
    }
    }
}

/**
 * Top Bar matching general application design:
 * - Pure icon for voice call & pure icon for video call
 * - Clicking name navigates to user profile
 * - Clicking avatar checks story/status
 * - Clean white background with subtle border
 */
private fun isSameCalendarDay(t1: Long, t2: Long): Boolean {
    if (t1 <= 0L || t2 <= 0L) return false
    val c1 = Calendar.getInstance().apply { timeInMillis = t1 }
    val c2 = Calendar.getInstance().apply { timeInMillis = t2 }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
        c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

private fun formatMessengerLastSeenArabic(lastSeenMs: Long): String {
    if (lastSeenMs <= 0L) return "غير متصل"
    val diffMs = (CloudflareClient.estimatedServerNowMs() - lastSeenMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        mins < 2L -> "نشط منذ دقيقة"
        mins < 60L -> "نشط منذ $mins دقيقة"
        hours == 1L -> "نشط منذ ساعة"
        hours == 2L -> "نشط منذ ساعتين"
        hours <= 10L -> "نشط منذ $hours ساعات"
        hours < 24L -> "نشط منذ $hours ساعة"
        days == 1L -> "نشط منذ يوم"
        else -> "نشط منذ $days أيام"
    }
}

@Composable
fun MessengerDateSeparator(timestampMs: Long) {
    val label = remember(timestampMs) {
        val arabicLocale = Locale("ar")
        val timePart = SimpleDateFormat("h:mm a", arabicLocale).format(Date(timestampMs))
            .replace("AM", "ص").replace("PM", "م")
        if (isSameCalendarDay(timestampMs, System.currentTimeMillis())) {
            "اليوم الساعة $timePart"
        } else {
            val datePart = SimpleDateFormat("d MMMM", arabicLocale).format(Date(timestampMs))
            "$datePart الساعة $timePart"
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color(0xFF8A8D91),
            fontSize = 11.5.sp,
            fontFamily = TajawalFontFamily,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Pure Messenger Top Bar matching user screenshots:
 * - White seamless bar
 * - Back arrow (#5C4DFF), Avatar (+ green dot ONLY when online), Name + Status/Last seen
 * - 3 vibrant purple-blue borderless icons: Audio Call, Video Call, Info
 */
@Composable
fun ChatTopBar(
    targetUserId: String = "",
    userName: String = "محادثة",
    isOnline: Boolean = true,
    lastSeenMs: Long = 0L,
    isTyping: Boolean = false,
    avatarUrl: String = "",
    canCommunicate: Boolean = true,
    onAvatarClick: () -> Unit = {},
    onNameClick: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val hasStory = remember(targetUserId, userName) {
        StoryManager.hasActiveStory(context, targetUserId, userName)
    }
    val initialChar = remember(userName) { userName.take(1).uppercase().ifEmpty { "ص" } }
    val tokens = appTokens()
    val messengerPurple = tokens.primary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (tokens.isBlueGlass) Color(0xE8F4F9FF) else tokens.surface
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Back Button
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowForward,
                    contentDescription = "رجوع",
                    tint = messengerPurple,
                    modifier = Modifier.size(22.dp)
                )
            }

            val hasUnviewedPeerStory = remember(targetUserId, userName, StoryManager.storyRevision) {
                StoryManager.hasUnviewedStory(context, targetUserId, userName)
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onAvatarClick() },
                contentAlignment = Alignment.Center
            ) {
                StoryAvatarRing(
                    hasStory = hasStory,
                    hasUnviewed = hasUnviewedPeerStory,
                    ringWidth = 2.dp,
                    innerPadding = 1.5.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(Color(0xFFE4E6EB)),
                        contentAlignment = Alignment.Center
                    ) {
                    val avatarModel = remember(avatarUrl, targetUserId, userName) {
                        CloudflareClient.resolveAvatarModel(context, avatarUrl, targetUserId, userName)
                    }
                    if (avatarModel.toString().isNotBlank()) {
                        val avatarRequest = remember(avatarModel) {
                            ImageRequest.Builder(context)
                                .data(avatarModel)
                                .crossfade(true)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .networkCachePolicy(CachePolicy.ENABLED)
                                .build()
                        }
                        SubcomposeAsyncImage(
                            model = avatarRequest,
                            contentDescription = "الصورة الشخصية",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop,
                            loading = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = initialChar,
                                        color = Color(0xFF006AFF),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            },
                            error = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = initialChar,
                                        color = Color(0xFF006AFF),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                        )
                    } else {
                        Text(
                            text = initialChar,
                            color = Color(0xFF006AFF),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            fontFamily = TajawalFontFamily
                        )
                    }
                }
                }
                if (isOnline) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .align(Alignment.BottomEnd)
                            .background(Color(0xFF31A24C), CircleShape)
                            .border(2.dp, Color.White, CircleShape)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // User Name & Status Column -> Opens Profile
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onNameClick() }
            ) {
                Text(
                    text = userName,
                    color = tokens.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    fontFamily = TajawalFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val statusText = when {
                    isTyping -> "يكتب الآن..."
                    isOnline -> "نشط الآن"
                    else -> formatMessengerLastSeenArabic(lastSeenMs)
                }
                Text(
                    text = statusText,
                    color = if (isTyping) tokens.primary else tokens.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    fontFamily = TajawalFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 1. Voice Call pure icon
            IconButton(
                onClick = {
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (targetUserId.isBlank()) {
                        Toast.makeText(context, "تعذر بدء المكالمة: معرف المستخدم غير متاح", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (CloudflareClient.isSelfUserIdentifier(context, targetUserId, userName)) {
                        Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (CallActivity.isCallActive || CallSignalingManager.currentSession != null) {
                        Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    val myUserId = CloudflareClient.getCurrentUserId(context)
                    val callRoomId = "call_" + listOf(myUserId, targetUserId).sorted().joinToString("_") + "_" + System.currentTimeMillis()
                    val intent = Intent(context, CallActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        putExtra("callID", callRoomId)
                        putExtra("isVideo", false)
                        putExtra("isIncoming", false)
                        putExtra("targetUserId", targetUserId)
                        putExtra("targetUserName", userName)
                        putExtra("targetUserAvatar", avatarUrl)
                    }
                    context.startActivity(intent)
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Call,
                    contentDescription = "اتصال صوتي",
                    tint = if (canCommunicate) messengerPurple else Color(0xFF94A3B8),
                    modifier = Modifier.size(22.dp)
                )
            }

            // 2. Video Call pure icon
            IconButton(
                onClick = {
                    if (!canCommunicate) {
                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً للمراسلة والاتصال", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (targetUserId.isBlank()) {
                        Toast.makeText(context, "تعذر بدء المكالمة: معرف المستخدم غير متاح", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (CloudflareClient.isSelfUserIdentifier(context, targetUserId, userName)) {
                        Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    if (CallActivity.isCallActive || CallSignalingManager.currentSession != null) {
                        Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    val myUserId = CloudflareClient.getCurrentUserId(context)
                    val callRoomId = "call_" + listOf(myUserId, targetUserId).sorted().joinToString("_") + "_" + System.currentTimeMillis()
                    val intent = Intent(context, CallActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        putExtra("callID", callRoomId)
                        putExtra("isVideo", true)
                        putExtra("isIncoming", false)
                        putExtra("targetUserId", targetUserId)
                        putExtra("targetUserName", userName)
                        putExtra("targetUserAvatar", avatarUrl)
                    }
                    context.startActivity(intent)
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = "اتصال فيديو",
                    tint = if (canCommunicate) messengerPurple else Color(0xFF94A3B8),
                    modifier = Modifier.size(24.dp)
                )
            }

            // 3. Info pure icon -> Opens User Profile
            IconButton(
                onClick = onNameClick,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "معلومات المحادثة",
                    tint = messengerPurple,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFEEEEEE))
    }
}

/**
 * Ongoing Call Top Telegram-Style Banner
 */
@Composable
fun OngoingCallTopBanner(
    callerName: String,
    duration: String,
    isVideo: Boolean,
    onReturnToCall: () -> Unit,
    onEndCall: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val dotAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onReturnToCall() },
        color = Color(0xFF1B3D30),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xFF16382B),
                            Color(0xFF1B4334),
                            Color(0xFF122E23)
                        )
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Right section: Pulsing dot + Call icon + Caller info + Time
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Pulsing Green Live Badge
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22C55E).copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF22C55E).copy(alpha = dotAlpha))
                    )
                    Icon(
                        imageVector = if (isVideo) Icons.Default.Videocam else Icons.Default.PhoneInTalk,
                        contentDescription = null,
                        tint = Color(0xFF4ADE80),
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = callerName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            fontFamily = TajawalFontFamily
                        )
                        Text(
                            text = "•",
                            color = Color(0xFF86EFAC),
                            fontSize = 12.sp
                        )
                        Text(
                            text = duration,
                            color = Color(0xFF86EFAC),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    Text(
                        text = "مكالمة جارية • اضغط للعودة للشاشة",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontFamily = TajawalFontFamily
                    )
                }
            }

            // Left section: Red End Call Button
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEF4444))
                    .clickable { onEndCall() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CallEnd,
                    contentDescription = "إنهاء المكالمة",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Story Viewer Dialog
 */
@Composable
fun StoryViewerDialog(
    story: UserStory,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val myUser = remember { com.almahala.netplay.UserManager.getCurrentUser(context) }
    val myId = myUser?.id.orEmpty()
    val myName = myUser?.fullName?.ifBlank { myUser.username }.orEmpty()
    val isOwn = (myId.isNotBlank() && story.userId.equals(myId, ignoreCase = true)) ||
        (myName.isNotBlank() && story.userName.equals(myName, ignoreCase = true))
    val groupStories = remember(story.id) {
        StoryManager.getStoriesForUser(context, story.userId, story.userName).ifEmpty { listOf(story) }
    }
    WhatsAppStoryViewerDialog(
        stories = groupStories,
        isOwnStory = isOwn,
        viewerName = myName,
        onDismiss = onDismiss,
        onDeleteStory = { id ->
            StoryManager.deleteStory(context, id)
            onDismiss()
        },
        onSendReply = { target, text ->
            if (target.userId.isNotBlank()) {
                CloudflareClient.sendCloudflareMessage(
                    context = context,
                    receiverId = target.userId,
                    text = text.trim(),
                    type = "text",
                    replyToId = target.id,
                    replyToSender = "حالة • ${target.userName.ifBlank { "مستخدم" }}",
                    replyToText = StoryManager.summarizeStoryForReply(target),
                    replyToType = StoryManager.encodeStoryReplyType(target)
                ) { ok, _ ->
                    Toast.makeText(
                        context,
                        if (ok) "تم إرسال ردك" else "تعذر إرسال الرد حالياً",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    )
}

// ----------------- Messenger-Matched Bubbles & Receipt Checkmarks -----------------

@Composable
private fun IncomingMiniAvatarSlot(
    showAvatar: Boolean,
    avatarUrl: String,
    targetUserId: String,
    userName: String,
    isOnline: Boolean
) {
    val context = LocalContext.current
    if (!showAvatar) {
        Spacer(modifier = Modifier.width(34.dp))
        return
    }
    val initialChar = remember(userName) { userName.take(1).uppercase().ifEmpty { "ص" } }
    Box(
        modifier = Modifier
            .width(34.dp)
            .padding(end = 6.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(modifier = Modifier.size(28.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Color(0xFFE4E6EB)),
                contentAlignment = Alignment.Center
            ) {
                val model = remember(avatarUrl, targetUserId, userName) {
                    CloudflareClient.resolveAvatarModel(context, avatarUrl, targetUserId, userName)
                }
                if (model.toString().isNotBlank()) {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(model)
                            .crossfade(true)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .build(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop,
                        error = {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(initialChar, color = Color(0xFF65676B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    )
                } else {
                    Text(initialChar, color = Color(0xFF65676B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (isOnline) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .align(Alignment.BottomEnd)
                        .background(Color(0xFF31A24C), CircleShape)
                        .border(1.5.dp, Color.White, CircleShape)
                )
            }
        }
    }
}

@Composable
fun MessageReceiptIndicator(
    status: MessageStatus,
    onRetry: (() -> Unit)? = null
) {
    val brownColor = Color(0xFF8B5A2B)
    val blueColor = Color(0xFF0084FF)

    Row(
        modifier = Modifier.padding(top = 2.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        when (status) {
            MessageStatus.SENDING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    color = Color(0xFF006AFF),
                    strokeWidth = 1.5.dp
                )
            }
            MessageStatus.SENT -> {
                // علامة واحدة بنية عند الإرسال
                Icon(
                    imageVector = Icons.Default.Done,
                    contentDescription = "تم الإرسال",
                    tint = brownColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            MessageStatus.DELIVERED -> {
                // علامتان بنيتان عند الوصول للطرف الآخر
                Icon(
                    imageVector = Icons.Default.DoneAll,
                    contentDescription = "تم التوصيل",
                    tint = brownColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            MessageStatus.READ -> {
                // علامتان زرقاوان عند مشاهدة الرسالة
                Icon(
                    imageVector = Icons.Default.DoneAll,
                    contentDescription = "تمت المشاهدة",
                    tint = blueColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            MessageStatus.FAILED -> {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = "تعذر الإرسال",
                    tint = Color(0xFFDC2626),
                    modifier = Modifier
                        .size(13.dp)
                        .let { mod -> if (onRetry != null) mod.clickable { onRetry() } else mod }
                )
                Text(
                    text = if (onRetry != null) "تعذر الإرسال • اضغط للمحاولة" else "تعذر الإرسال",
                    color = Color(0xFFDC2626),
                    fontFamily = TajawalFontFamily,
                    fontSize = 10.sp,
                    modifier = Modifier.let { mod -> if (onRetry != null) mod.clickable { onRetry() } else mod }
                )
            }
        }
    }
}

@Composable
fun MessageReplyQuoteHeader(
    replyToSender: String,
    replyToText: String,
    isOutgoing: Boolean,
    replyToType: String = "",
    onClick: () -> Unit = {}
) {
    val tokens = appTokens()
    val containerBg = if (isOutgoing) Color.White.copy(alpha = 0.20f) else tokens.primarySoft
    val barColor = if (isOutgoing) Color.White else tokens.primary
    val senderColor = if (isOutgoing) Color.White else tokens.primary
    val previewColor = if (isOutgoing) Color.White.copy(alpha = 0.92f) else tokens.textSecondary
    val parsedStory = remember(replyToType) { StoryManager.parseStoryReply(replyToType) }

    Row(
        modifier = Modifier
            .widthIn(min = 120.dp, max = 250.dp)
            .padding(bottom = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(containerBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(if (parsedStory != null) 40.dp else 28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(barColor)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f, fill = false)) {
            if (replyToSender.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (parsedStory != null) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = senderColor,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Text(
                        text = replyToSender,
                        color = senderColor,
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = replyToText,
                color = previewColor,
                fontFamily = TajawalFontFamily,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (parsedStory != null) {
            Spacer(modifier = Modifier.width(8.dp))
            val gradient = StoryManager.textGradients[parsedStory.bgIndex.coerceIn(0, StoryManager.textGradients.lastIndex)]
            when {
                parsedStory.type == StoryType.PHOTO && parsedStory.mediaUrl.isNotBlank() -> {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(parsedStory.mediaUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(gradient)),
                        error = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Brush.linearGradient(gradient)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    )
                }
                parsedStory.type == StoryType.AUDIO -> {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(gradient)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(gradient))
                            .padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = replyToText.take(12),
                            color = Color.White,
                            fontSize = 7.5.sp,
                            lineHeight = 9.sp,
                            fontFamily = TajawalFontFamily,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextBubble(
    text: String,
    timestamp: String,
    isOutgoing: Boolean,
    status: MessageStatus = MessageStatus.SENT,
    isFirstInGroup: Boolean = true,
    isLastInGroup: Boolean = true,
    avatarUrl: String = "",
    targetUserId: String = "",
    userName: String = "",
    isTargetOnline: Boolean = false,
    replyToSender: String = "",
    replyToText: String = "",
    replyToType: String = "",
    isEdited: Boolean = false,
    onReplyQuoteClick: () -> Unit = {},
    onClickOverride: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    val tokens = appTokens()
    val outgoingBrush = if (status == MessageStatus.FAILED) {
        Brush.horizontalGradient(listOf(Color(0xFFEF4444), Color(0xFFDC2626)))
    } else if (tokens.isBlueGlass) {
        Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark))
    } else {
        Brush.horizontalGradient(listOf(tokens.primary, tokens.primary))
    }
    val incomingBrush = if (tokens.isBlueGlass) {
        Brush.verticalGradient(listOf(Color(0xF6FFFFFF), Color(0xECF1F7FF)))
    } else {
        Brush.verticalGradient(listOf(tokens.surfaceVariant, tokens.surfaceVariant))
    }

    // In RTL: Arrangement.End is LEFT side (outgoing blue), Arrangement.Start is RIGHT side (incoming frosted glass)
    val bubbleShape = if (isOutgoing) {
        RoundedCornerShape(
            topStart = if (isFirstInGroup) 20.dp else 6.dp,
            bottomStart = if (isLastInGroup) 20.dp else 6.dp,
            topEnd = 20.dp,
            bottomEnd = 20.dp
        )
    } else {
        RoundedCornerShape(
            topStart = 20.dp,
            bottomStart = 20.dp,
            topEnd = if (isFirstInGroup) 20.dp else 6.dp,
            bottomEnd = if (isLastInGroup) 20.dp else 6.dp
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            IncomingMiniAvatarSlot(
                showAvatar = isLastInGroup,
                avatarUrl = avatarUrl,
                targetUserId = targetUserId,
                userName = userName,
                isOnline = isTargetOnline
            )
        }

        Column(
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 268.dp)
                    .clip(bubbleShape)
                    .background(if (isOutgoing) outgoingBrush else incomingBrush)
                    .then(
                        if (!isOutgoing && tokens.isBlueGlass) {
                            Modifier.border(0.9.dp, tokens.border.copy(alpha = 0.85f), bubbleShape)
                        } else {
                            Modifier
                        }
                    )
                    .combinedClickable(
                        onClick = {
                            if (onClickOverride != null) {
                                onClickOverride()
                            } else if (isOutgoing && status == MessageStatus.FAILED) {
                                onRetry?.invoke()
                            }
                        },
                        onLongClick = onLongClick
                    )
                    .padding(horizontal = 15.dp, vertical = 9.dp)
            ) {
                Column {
                    if (replyToText.isNotBlank()) {
                        MessageReplyQuoteHeader(
                            replyToSender = replyToSender,
                            replyToText = replyToText,
                            isOutgoing = isOutgoing,
                            replyToType = replyToType,
                            onClick = onReplyQuoteClick
                        )
                    }
                    val chatFontSp = com.almahala.netplay.AppSettingsManager.chatFontSizeState.value.coerceIn(12f, 24f)
                    Text(
                        text = text,
                        color = if (isOutgoing) Color.White else tokens.textPrimary,
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = chatFontSp.sp,
                        lineHeight = (chatFontSp + 6f).sp
                    )
                    if (isEdited) {
                        Text(
                            text = "تم تعديلها",
                            color = if (isOutgoing) Color.White.copy(alpha = 0.72f) else Color(0xFF65676B),
                            fontFamily = TajawalFontFamily,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }

            if (isOutgoing) {
                val effectiveStatus = if (status == MessageStatus.READ && !com.almahala.netplay.AppSettingsManager.isReadReceiptsState.value) {
                    MessageStatus.DELIVERED
                } else {
                    status
                }
                MessageReceiptIndicator(status = effectiveStatus, onRetry = onRetry)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SinglePhotoBubble(
    url: String,
    timestamp: String,
    isOutgoing: Boolean,
    status: MessageStatus = MessageStatus.SENT,
    showIncomingAvatar: Boolean = false,
    avatarUrl: String = "",
    targetUserId: String = "",
    userName: String = "",
    isTargetOnline: Boolean = false,
    replyToSender: String = "",
    replyToText: String = "",
    replyToType: String = "",
    onReplyQuoteClick: () -> Unit = {},
    onPhotoClick: (String) -> Unit = {},
    onLongClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val imageModel = remember(url) { resolveMediaUrl(context, url) }
    val coilRequest = remember(imageModel) {
        ImageRequest.Builder(context)
            .data(imageModel)
            .crossfade(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    LaunchedEffect(url) {
        ensureMediaCachedLocally(context, url)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            IncomingMiniAvatarSlot(
                showAvatar = showIncomingAvatar,
                avatarUrl = avatarUrl,
                targetUserId = targetUserId,
                userName = userName,
                isOnline = isTargetOnline
            )
        }

        Column(
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            if (replyToText.isNotBlank()) {
                MessageReplyQuoteHeader(
                    replyToSender = replyToSender,
                    replyToText = replyToText,
                    isOutgoing = false,
                    replyToType = replyToType,
                    onClick = onReplyQuoteClick
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 180.dp, max = 235.dp)
                        .height(250.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFFF0F2F5))
                        .let { mod ->
                            if (isOutgoing && status == MessageStatus.FAILED) {
                                mod.border(1.5.dp, Color(0xFFDC2626), RoundedCornerShape(18.dp))
                            } else mod
                        }
                        .combinedClickable(
                            onClick = { onPhotoClick(url) },
                            onLongClick = onLongClick
                        )
                ) {
                    AsyncImage(
                        model = coilRequest,
                        contentDescription = "صورة",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }

                // Incoming photo quick share/forward circular icon matching Messenger screenshot
                if (!isOutgoing) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF0F2F5))
                            .clickable { shareImageContent(context, imageModel) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Reply,
                            contentDescription = "إعادة توجيه",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isOutgoing) {
                MessageReceiptIndicator(status = status)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MultiPhotoBubble(
    urls: List<String>,
    timestamp: String,
    isOutgoing: Boolean,
    status: MessageStatus = MessageStatus.SENT,
    showIncomingAvatar: Boolean = false,
    avatarUrl: String = "",
    targetUserId: String = "",
    userName: String = "",
    isTargetOnline: Boolean = false,
    onPhotoClick: (String) -> Unit = {},
    onLongClick: () -> Unit = {}
) {
    val context = LocalContext.current
    LaunchedEffect(urls) {
        urls.forEach { ensureMediaCachedLocally(context, it) }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            IncomingMiniAvatarSlot(
                showAvatar = showIncomingAvatar,
                avatarUrl = avatarUrl,
                targetUserId = targetUserId,
                userName = userName,
                isOnline = isTargetOnline
            )
        }

        Column(
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start,
            modifier = Modifier.fillMaxWidth(0.75f)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFFF0F2F5))
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.height(120.dp)) {
                    urls.take(2).forEach { itemUrl ->
                        val model = remember(itemUrl) { resolveMediaUrl(context, itemUrl) }
                        val coilReq = remember(model) {
                            ImageRequest.Builder(context)
                                .data(model)
                                .crossfade(true)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .networkCachePolicy(CachePolicy.ENABLED)
                                .build()
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(Color(0xFFE4E6EB))
                                .combinedClickable(
                                    onClick = { onPhotoClick(itemUrl) },
                                    onLongClick = onLongClick
                                )
                        ) {
                            AsyncImage(
                                model = coilReq,
                                contentDescription = "صورة",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }
            }

            if (isOutgoing) {
                MessageReceiptIndicator(status = status)
            }
        }
    }
}

@Composable
fun FullscreenPhotoViewerDialog(
    data: FullscreenPhotoViewerData,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onSendReply: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showQuickReactions by remember { mutableStateOf(false) }
    var replyText by remember { mutableStateOf("") }
    val imageModel = remember(data.url) { resolveMediaUrl(context, data.url) }
    val messengerBlue = Color(0xFF006AFF)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // 1. TOP BAR (Pure white background; Start/Right: blue X; End/Left: MoreVert, Download, AddToPhotos)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "إغلاق",
                        tint = messengerBlue,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = onSave) {
                        Icon(
                            imageVector = Icons.Default.AddToPhotos,
                            contentDescription = "حفظ في الألبوم",
                            tint = messengerBlue,
                            modifier = Modifier.size(23.dp)
                        )
                    }

                    IconButton(onClick = onSave) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "تنزيل",
                            tint = messengerBlue,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "المزيد",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            modifier = Modifier.background(Color.White)
                        ) {
                            DropdownMenuItem(
                                text = { Text("حفظ الصورة", fontFamily = TajawalFontFamily, color = Color(0xFF050505)) },
                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, tint = messengerBlue) },
                                onClick = {
                                    showMoreMenu = false
                                    onSave()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("مشاركة", fontFamily = TajawalFontFamily, color = Color(0xFF050505)) },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, tint = messengerBlue) },
                                onClick = {
                                    showMoreMenu = false
                                    onShare()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("حذف من المحادثة", fontFamily = TajawalFontFamily, color = Color(0xFFDC2626)) },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFDC2626)) },
                                onClick = {
                                    showMoreMenu = false
                                    showDeleteConfirm = true
                                }
                            )
                        }
                    }
                }
            }

            // 2. CENTER PHOTO CARD (Rounded corners on pure white background matching Screenshot 3)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(imageModel)
                        .crossfade(true)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .networkCachePolicy(CachePolicy.ENABLED)
                        .build(),
                    contentDescription = "عرض الصورة كاملة",
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp)),
                    contentScale = ContentScale.Fit,
                    loading = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFFF0F2F5)),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                color = messengerBlue,
                                strokeWidth = 3.dp
                            )
                        }
                    },
                    error = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFFF0F2F5)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BrokenImage,
                                    contentDescription = null,
                                    tint = Color(0xFF8A8D91),
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = "تعذر تحميل الصورة",
                                    color = Color(0xFF65676B),
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                )
            }

            // Quick emoji reaction strip when emoji button tapped
            if (showQuickReactions) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFFF0F2F5))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                        Text(
                            text = emoji,
                            fontSize = 22.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    showQuickReactions = false
                                    onSendReply(emoji)
                                    Toast.makeText(context, "تم إرسال التفاعل $emoji", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // 3. BOTTOM ACTION BAR (Pure white matching Screenshot 3: Start ThumbUp, Center "رسالة" pill, End Image & Emoji)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Start (Right edge in RTL): Blue ThumbUp
                IconButton(
                    onClick = {
                        onSendReply("👍")
                        Toast.makeText(context, "تم إرسال 👍", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ThumbUp,
                        contentDescription = "إعجاب",
                        tint = messengerBlue,
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Center: Soft gray pill with "رسالة" placeholder
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFFF0F2F5))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sendOnEnterEnabled = com.almahala.netplay.AppSettingsManager.isSendOnEnterState.value
                    BasicTextField(
                        value = replyText,
                        onValueChange = { replyText = it },
                        singleLine = sendOnEnterEnabled,
                        maxLines = if (sendOnEnterEnabled) 1 else 4,
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (sendOnEnterEnabled) ImeAction.Send else ImeAction.Default
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (sendOnEnterEnabled) {
                                    val msg = replyText.trim()
                                    if (msg.isNotEmpty()) {
                                        onSendReply(msg)
                                        replyText = ""
                                        Toast.makeText(context, "تم إرسال الرد", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        ),
                        textStyle = TextStyle(
                            color = Color(0xFF050505),
                            fontSize = 14.sp,
                            fontFamily = TajawalFontFamily
                        ),
                        cursorBrush = SolidColor(messengerBlue),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            if (replyText.isEmpty()) {
                                Text(
                                    text = "رسالة",
                                    color = Color(0xFF65676B),
                                    fontSize = 14.sp,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                            innerTextField()
                        }
                    )
                    if (replyText.isNotBlank()) {
                        IconButton(
                            onClick = {
                                val msg = replyText.trim()
                                if (msg.isNotEmpty()) {
                                    onSendReply(msg)
                                    replyText = ""
                                    Toast.makeText(context, "تم إرسال الرد", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Send,
                                contentDescription = "إرسال",
                                tint = messengerBlue,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // End (Left side in RTL): Gallery icon & Emoji-plus icon
                IconButton(
                    onClick = onShare,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = "مشاركة الصورة",
                        tint = messengerBlue,
                        modifier = Modifier.size(24.dp)
                    )
                }

                IconButton(
                    onClick = { showQuickReactions = !showQuickReactions },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AddReaction,
                        contentDescription = "تفاعل",
                        tint = messengerBlue,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }

    // Delete Confirmation Dialog
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            properties = DialogProperties(
                securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
            ),
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    text = "حذف الصورة",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A),
                    fontSize = 17.sp
                )
            },
            text = {
                Text(
                    text = "هل أنت متأكد من حذف هذه الصورة من سجل المحادثة؟",
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF64748B),
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "حذف",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(
                        text = "إلغاء",
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF64748B)
                    )
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocumentBubble(
    content: MessageContent.Document,
    timestamp: String,
    isOutgoing: Boolean,
    status: MessageStatus = MessageStatus.SENT,
    showIncomingAvatar: Boolean = false,
    avatarUrl: String = "",
    targetUserId: String = "",
    userName: String = "",
    isTargetOnline: Boolean = false,
    replyToSender: String = "",
    replyToText: String = "",
    replyToType: String = "",
    onReplyQuoteClick: () -> Unit = {},
    onClickOverride: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val isAudio = content.type == "audio"
    var isAudioPlaying by remember { mutableStateOf(false) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(content.mediaUrl, content.name) {
        onDispose {
            try { mediaPlayerRef?.stop() } catch (_: Exception) {}
            try { mediaPlayerRef?.release() } catch (_: Exception) {}
            mediaPlayerRef = null
            isAudioPlaying = false
        }
    }

    fun toggleAudioPlayback() {
        val existing = mediaPlayerRef
        if (existing != null) {
            try {
                if (existing.isPlaying) {
                    existing.pause()
                    isAudioPlaying = false
                } else {
                    existing.start()
                    isAudioPlaying = true
                }
                return
            } catch (_: Exception) {
                try { existing.release() } catch (_: Exception) {}
                mediaPlayerRef = null
                isAudioPlaying = false
            }
        }
        val rawSrc = content.mediaUrl.ifBlank { content.name }
        val resolved = resolveMediaUrl(context, rawSrc)
        val dataSource = when (resolved) {
            is File -> resolved.absolutePath
            is Uri -> resolved.toString()
            else -> resolved.toString()
        }
        if (dataSource.isBlank()) {
            Toast.makeText(context, "الملف الصوتي غير متوفر", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setDataSource(dataSource)
                setOnPreparedListener { player ->
                    player.start()
                    isAudioPlaying = true
                }
                setOnCompletionListener {
                    isAudioPlaying = false
                }
                setOnErrorListener { _, _, _ ->
                    isAudioPlaying = false
                    Toast.makeText(context, "تعذر تشغيل المقطع الصوتي", Toast.LENGTH_SHORT).show()
                    true
                }
                prepareAsync()
            }
            mediaPlayerRef = mp
        } catch (_: Exception) {
            isAudioPlaying = false
            Toast.makeText(context, "تعذر تشغيل المقطع الصوتي", Toast.LENGTH_SHORT).show()
        }
    }

    val outgoingBg = if (status == MessageStatus.FAILED) Color(0xFFDC2626) else Color(0xFF006AFF)
    val incomingBg = Color(0xFFF0F0F0)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            IncomingMiniAvatarSlot(
                showAvatar = showIncomingAvatar,
                avatarUrl = avatarUrl,
                targetUserId = targetUserId,
                userName = userName,
                isOnline = isTargetOnline
            )
        }

        Column(
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start,
            modifier = Modifier.fillMaxWidth(0.78f)
        ) {
            if (replyToText.isNotBlank()) {
                MessageReplyQuoteHeader(
                    replyToSender = replyToSender,
                    replyToText = replyToText,
                    isOutgoing = false,
                    replyToType = replyToType,
                    onClick = onReplyQuoteClick
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .combinedClickable(
                        onClick = {
                            if (onClickOverride != null) {
                                onClickOverride()
                            } else if (isAudio) {
                                toggleAudioPlayback()
                            } else {
                                Toast.makeText(context, "الملف: ${content.name}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onLongClick = onLongClick
                    )
                    .background(if (isOutgoing) outgoingBg else incomingBg, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(
                            if (isOutgoing) Color.White.copy(alpha = 0.2f) else Color.White,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isOutgoing && status == MessageStatus.SENDING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else if (isOutgoing && status == MessageStatus.FAILED) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = "تعذر الإرسال",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    } else if (isAudio) {
                        Icon(
                            imageVector = if (isAudioPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isAudioPlaying) "إيقاف مؤقت" else "تشغيل",
                            tint = if (isOutgoing) Color.White else Color(0xFF006AFF),
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.InsertDriveFile,
                            contentDescription = null,
                            tint = if (isOutgoing) Color.White else Color(0xFF006AFF),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isAudio) "رسالة صوتية" else content.name,
                        color = if (isOutgoing) Color.White else Color(0xFF050505),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        fontFamily = TajawalFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isAudio) "${if (isAudioPlaying) "جاري التشغيل • " else ""}${content.size}" else content.size,
                        color = if (isOutgoing) Color.White.copy(alpha = 0.85f) else Color(0xFF65676B),
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily
                    )
                }
            }

            if (isOutgoing) {
                MessageReceiptIndicator(status = status)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MapCardBubble(
    content: MessageContent.Location,
    timestamp: String,
    isOutgoing: Boolean,
    onClickOverride: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFFF0F2F5))
                .combinedClickable(onClick = { onClickOverride?.invoke() }, onLongClick = onLongClick)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .background(Color(0xFFE4E6EB))
            ) {
                AsyncImage(
                    model = "https://images.unsplash.com/photo-1524661135-423995f22d0b?q=80&w=400&h=300&fit=crop",
                    contentDescription = "خريطة",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = content.address,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF050505)
                )
                Text(
                    text = "${content.city} • $timestamp",
                    fontSize = 11.5.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF65676B)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CallBubble(
    content: MessageContent.Call,
    timestamp: String,
    isOutgoing: Boolean,
    targetUserName: String,
    showIncomingAvatar: Boolean = false,
    avatarUrl: String = "",
    targetUserId: String = "",
    isTargetOnline: Boolean = false,
    onJoinCall: () -> Unit,
    onClickOverride: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    val isVideo = content.isVideo
    val isMissed = !isOutgoing || content.statusText.contains("فائتة") || content.statusText.contains("لم يتم الرد")
    val badgeBg = if (isMissed) Color(0xFFFA3E3E) else Color(0xFF006AFF)
    val badgeIcon = when {
        isMissed -> Icons.Default.PhoneMissed
        isVideo -> Icons.Default.Videocam
        else -> Icons.Default.Call
    }
    val callTitle = when {
        content.statusText.isNotBlank() && content.statusText != "مكالمة صوتية" && content.statusText != "مكالمة فيديو" -> content.statusText
        isMissed && isVideo -> "مكالمة فيديو لم يتم الرد عليها"
        isMissed -> "مكالمة صوتية لم يتم الرد عليها"
        isVideo -> "مكالمة فيديو"
        else -> "مكالمة صوتية"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            IncomingMiniAvatarSlot(
                showAvatar = showIncomingAvatar,
                avatarUrl = avatarUrl,
                targetUserId = targetUserId,
                userName = targetUserName,
                isOnline = isTargetOnline
            )
        }

        Column(
            modifier = Modifier
                .widthIn(min = 235.dp, max = 275.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFFF0F2F5))
                .combinedClickable(onClick = { onClickOverride?.invoke() }, onLongClick = onLongClick)
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = callTitle,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = callTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF050505),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = timestamp,
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF65676B)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                onClick = onJoinCall,
                color = Color.White,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "إعادة الاتصال",
                        color = Color(0xFF050505),
                        fontSize = 14.sp,
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SnapMediaBubble(
    content: MessageContent.Snap,
    timestamp: String,
    isOutgoing: Boolean,
    onClickOverride: (() -> Unit)? = null,
    onLongClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Row(
            modifier = Modifier
                .widthIn(min = 160.dp, max = 220.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White, RoundedCornerShape(16.dp))
                .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(16.dp))
                .combinedClickable(onClick = { onClickOverride?.invoke() }, onLongClick = onLongClick)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.LocalFireDepartment,
                contentDescription = "Snap",
                tint = Color(0xFFD97706),
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = "رسالة مؤقتة",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    fontFamily = TajawalFontFamily,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = "${content.timer} ثواني • $timestamp",
                    color = Color(0xFF64748B),
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily
                )
            }
        }
    }
}


