@file:Suppress("DEPRECATION")

package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Camera
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.UserProfile
import com.almahala.netplay.network.CloudflareClient
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean

data class ParsedAccountQr(
    val username: String,
    val userId: String = ""
)

fun generateAccountQrPayload(username: String, userId: String): String {
    val cleanUser = username.trim().removePrefix("@")
    val cleanId = userId.trim()
    val encUser = Uri.encode(cleanUser)
    val encId = Uri.encode(cleanId)
    return "almahala://user?username=$encUser&id=$encId"
}

fun parseAccountQrPayload(raw: String): ParsedAccountQr? {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return null
    return try {
        when {
            trimmed.startsWith("almahala://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> {
                val uri = Uri.parse(trimmed)
                val u = uri.getQueryParameter("username")?.trim()?.removePrefix("@").orEmpty()
                val id = uri.getQueryParameter("id")?.trim().orEmpty()
                if (u.isNotBlank() || id.isNotBlank()) ParsedAccountQr(u.ifBlank { id }, id) else null
            }
            trimmed.startsWith("@") -> {
                val u = trimmed.removePrefix("@").trim()
                if (u.isNotBlank() && !u.contains(" ")) ParsedAccountQr(u) else null
            }
            trimmed.length in 2..64 && !trimmed.contains(" ") && !trimmed.contains("\n") -> {
                ParsedAccountQr(trimmed)
            }
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

fun generateQrBitmap(
    content: String,
    sizePx: Int = 520,
    fgColor: Int = android.graphics.Color.parseColor("#0A3A75"),
    bgColor: Int = android.graphics.Color.WHITE
): Bitmap? {
    if (content.isBlank()) return null
    return try {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
            put(EncodeHintType.CHARACTER_SET, "UTF-8")
            put(EncodeHintType.MARGIN, 1)
            put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
        }
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) fgColor else bgColor
            }
        }
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    } catch (_: Exception) {
        null
    }
}

private fun decodeQrFromYuv(data: ByteArray, width: Int, height: Int, reader: MultiFormatReader): String? {
    return try {
        val marginX = (width * 0.12f).toInt()
        val marginY = (height * 0.12f).toInt()
        val cropW = (width - marginX * 2).coerceAtLeast(1)
        val cropH = (height - marginY * 2).coerceAtLeast(1)
        val source = PlanarYUVLuminanceSource(data, width, height, marginX, marginY, cropW, cropH, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        reader.decodeWithState(bitmap)?.text
    } catch (_: Exception) {
        null
    } finally {
        reader.reset()
    }
}

private fun decodeQrFromUri(context: Context, uri: Uri): String? {
    return try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > 1024 || opts.outHeight / sample > 1024) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        bmp.recycle()
        val source = RGBLuminanceSource(w, h, pixels)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
            put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
            put(DecodeHintType.TRY_HARDER, true)
        }
        MultiFormatReader().apply { setHints(hints) }.decode(bitmap)?.text
    } catch (_: Exception) {
        null
    }
}

@Composable
fun AccountQrCodeCard(
    username: String,
    userId: String,
    displayName: String,
    sizeDp: Int = 200
) {
    val payload = remember(username, userId) {
        generateAccountQrPayload(username.ifBlank { displayName }, userId)
    }
    val qrBitmap = remember(payload) {
        generateQrBitmap(payload, sizePx = 560)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(1.5.dp, Color(0xFFBFDBFE)),
        shadowElevation = 4.dp
    ) {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = "باركود الحساب",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), color = Color(0xFF0878F9))
            }
        }
    }
}

@Composable
fun AccountQrScannerDialog(
    onDismiss: () -> Unit,
    onFriendAdded: ((username: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var flashOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var scannedResult by remember { mutableStateOf<ParsedAccountQr?>(null) }
    var matchedProfile by remember { mutableStateOf<UserProfile?>(null) }
    var isLookingUp by remember { mutableStateOf(false) }
    var isSendingRequest by remember { mutableStateOf(false) }
    var lookupError by remember { mutableStateOf<String?>(null) }

    val scanLocked = remember { AtomicBoolean(false) }

    fun handleRawQrText(rawText: String) {
        val parsed = parseAccountQrPayload(rawText)
        if (parsed == null) {
            Toast.makeText(context, "الباركود لا يخص حساب تطبيق المحلة", Toast.LENGTH_SHORT).show()
            scanLocked.set(false)
            return
        }
        val me = UserManager.getCurrentUser(context)
        val isSelf = (me != null && (
            (parsed.userId.isNotBlank() && parsed.userId.equals(me.id, ignoreCase = true)) ||
                parsed.username.equals(me.username, ignoreCase = true)
            ))
        if (isSelf) {
            Toast.makeText(context, "هذا باركود حسابك الشخصي", Toast.LENGTH_SHORT).show()
            scanLocked.set(false)
            return
        }
        scannedResult = parsed
        isLookingUp = true
        lookupError = null
        matchedProfile = null

        val query = parsed.username.ifBlank { parsed.userId }
        CloudflareClient.searchUsers(context, query) { ok, list ->
            val found = if (ok && !list.isNullOrEmpty()) {
                list.firstOrNull {
                    (parsed.userId.isNotBlank() && it.id.equals(parsed.userId, ignoreCase = true)) ||
                        it.username.equals(parsed.username, ignoreCase = true)
                } ?: list.first()
            } else null

            if (found != null) {
                matchedProfile = found
                isLookingUp = false
            } else {
                // Fallback: verify directly via public profile status
                CloudflareClient.fetchUserPublicProfile(context, parsed.userId.ifBlank { parsed.username }) { uname, dName, avatar, _ ->
                    if (uname.isNotBlank() || dName.isNotBlank()) {
                        matchedProfile = UserProfile(
                            id = parsed.userId.ifBlank { uname },
                            username = uname.ifBlank { parsed.username },
                            isAdmin = false,
                            createdAt = 0L,
                            fullName = dName.ifBlank { uname.ifBlank { parsed.username } },
                            avatar = avatar
                        )
                    } else {
                        lookupError = "لم يتم العثور على حساب مطابق للباركود (@${parsed.username})"
                    }
                    isLookingUp = false
                }
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            Toast.makeText(context, "اسمح بالكاميرا لمسح الباركود أو اختر صورة من المعرض", Toast.LENGTH_SHORT).show()
        }
    }

    val galleryQrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val decoded = withContext(Dispatchers.IO) { decodeQrFromUri(context, uri) }
                if (decoded != null) {
                    scanLocked.set(true)
                    handleRawQrText(decoded)
                } else {
                    Toast.makeText(context, "لم يتم العثور على باركود واضح في الصورة", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                cameraRef?.setPreviewCallback(null)
                cameraRef?.stopPreview()
                cameraRef?.release()
            } catch (_: Exception) {}
            cameraRef = null
        }
    }

    val infinite = rememberInfiniteTransition(label = "qrScanLine")
    val lineProgress by infinite.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(1700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "qrLineOffset"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = AppSettingsManager.composeSecurePolicy()
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF041328))
        ) {
            // Live Camera Preview (only while actively scanning)
            if (hasCameraPermission && scannedResult == null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            val reader = MultiFormatReader().apply {
                                setHints(
                                    EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
                                        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
                                        put(DecodeHintType.TRY_HARDER, true)
                                    }
                                )
                            }
                            val decodeWorkerBusy = AtomicBoolean(false)
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) {
                                    try {
                                        val cam = Camera.open()
                                        cam.setDisplayOrientation(90)
                                        val params = cam.parameters
                                        val supportedFocus = params.supportedFocusModes
                                        if (supportedFocus != null && supportedFocus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                                            params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                                        }
                                        val sizes = params.supportedPreviewSizes
                                        if (!sizes.isNullOrEmpty()) {
                                            val best = sizes.minByOrNull { kotlin.math.abs(it.width - 1280) + kotlin.math.abs(it.height - 720) }
                                            if (best != null) params.setPreviewSize(best.width, best.height)
                                        }
                                        cam.parameters = params
                                        cam.setPreviewDisplay(h)
                                        cam.setPreviewCallback { data, c ->
                                            if (scanLocked.get() || !decodeWorkerBusy.compareAndSet(false, true)) return@setPreviewCallback
                                            val pSize = try { c.parameters.previewSize } catch (_: Exception) { null }
                                            if (pSize == null || data == null) {
                                                decodeWorkerBusy.set(false)
                                                return@setPreviewCallback
                                            }
                                            val frameCopy = data.clone()
                                            scope.launch(Dispatchers.Default) {
                                                val resultText = decodeQrFromYuv(frameCopy, pSize.width, pSize.height, reader)
                                                if (!resultText.isNullOrBlank() && scanLocked.compareAndSet(false, true)) {
                                                    withContext(Dispatchers.Main) {
                                                        handleRawQrText(resultText)
                                                    }
                                                }
                                                decodeWorkerBusy.set(false)
                                            }
                                        }
                                        cam.startPreview()
                                        cameraRef = cam
                                    } catch (_: Exception) {}
                                }

                                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, ht: Int) {}

                                override fun surfaceDestroyed(h: SurfaceHolder) {
                                    try {
                                        cameraRef?.setPreviewCallback(null)
                                        cameraRef?.stopPreview()
                                        cameraRef?.release()
                                    } catch (_: Exception) {}
                                    cameraRef = null
                                }
                            })
                        }
                    }
                )
            }

            // Soft vignette overlay + top controls
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xCC061830),
                                Color.Transparent,
                                Color.Transparent,
                                Color(0xDD061830)
                            )
                        )
                    )
            )

            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.2f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                }
                Text(
                    text = "مسح باركود صديق",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily
                )
                Surface(
                    onClick = {
                        val cam = cameraRef ?: return@Surface
                        try {
                            val p = cam.parameters
                            val next = !flashOn
                            p.flashMode = if (next) Camera.Parameters.FLASH_MODE_TORCH else Camera.Parameters.FLASH_MODE_OFF
                            cam.parameters = p
                            flashOn = next
                        } catch (_: Exception) {}
                    },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = if (flashOn) 0.38f else 0.2f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (flashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "الفلاش",
                            tint = Color.White
                        )
                    }
                }
            }

            // Center Scan Frame OR Result Card
            if (scannedResult == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .size(250.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .border(2.5.dp, Color(0xFF60A5FA), RoundedCornerShape(28.dp))
                    ) {
                        if (hasCameraPermission) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .height(3.dp)
                                    .offset(y = maxHeight * lineProgress)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color.Transparent, Color(0xFF38BDF8), Color.White, Color(0xFF38BDF8), Color.Transparent)
                                        ),
                                        RoundedCornerShape(2.dp)
                                    )
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF0A2447)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = null,
                                    tint = Color(0xFF7DD3FC),
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (hasCameraPermission) "وجّه الكاميرا نحو باركود حساب صديقك" else "اسمح بصلاحية الكاميرا أو اختر صورة الباركود",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 14.sp,
                        fontFamily = TajawalFontFamily,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            } else {
                // Scanned Account Confirmation Card
                BlueGlassSurfaceCard(
                    cornerRadius = 24.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isLookingUp) {
                            CircularProgressIndicator(color = tokens.primary)
                            Text(
                                text = "جارٍ البحث عن الحساب...",
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary
                            )
                        } else if (lookupError != null) {
                            Text(
                                text = lookupError.orEmpty(),
                                fontFamily = TajawalFontFamily,
                                fontSize = 14.sp,
                                color = Color(0xFFDC2626),
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = {
                                    scannedResult = null
                                    lookupError = null
                                    scanLocked.set(false)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("إعادة المسح", fontFamily = TajawalFontFamily, color = Color.White)
                            }
                        } else {
                            val profile = matchedProfile
                            val displayName = profile?.fullName?.ifBlank { profile.username } ?: scannedResult!!.username
                            val handle = profile?.username?.ifBlank { scannedResult!!.username } ?: scannedResult!!.username
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(CircleShape)
                                    .background(tokens.primarySoft)
                                    .border(2.dp, tokens.primary, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                val model = CloudflareClient.resolveAvatarModel(context, profile?.avatar.orEmpty(), profile?.id, handle)
                                if (model.toString().isNotBlank()) {
                                    AsyncImage(
                                        model = model,
                                        contentDescription = displayName,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Text(
                                        text = displayName.take(1).uppercase().ifEmpty { "ص" },
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.primary,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                            Text(
                                text = displayName,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tokens.primarySoft,
                                border = BorderStroke(1.dp, tokens.borderStrong)
                            ) {
                                Text(
                                    text = "@$handle",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.primaryDark,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        scannedResult = null
                                        matchedProfile = null
                                        scanLocked.set(false)
                                    },
                                    enabled = !isSendingRequest,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("مسح آخر", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                                }
                                Button(
                                    onClick = {
                                        isSendingRequest = true
                                        CloudflareClient.sendFriendRequest(context, handle) { ok, msg ->
                                            isSendingRequest = false
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            if (ok) {
                                                onFriendAdded?.invoke(handle)
                                                onDismiss()
                                            }
                                        }
                                    },
                                    enabled = !isSendingRequest,
                                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1.3f)
                                ) {
                                    if (isSendingRequest) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(17.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("إضافة صديق", fontFamily = TajawalFontFamily, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Gallery Pick button
            Surface(
                onClick = { galleryQrLauncher.launch("image/*") },
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.2f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 32.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(
                        text = "اختيار صورة باركود من المعرض",
                        color = Color.White,
                        fontFamily = TajawalFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
