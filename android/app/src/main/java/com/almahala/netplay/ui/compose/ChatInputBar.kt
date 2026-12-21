package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInputBar(
    modifier: Modifier = Modifier,
    editingSeedKey: String = "",
    editingSeedText: String = "",
    isEditingMode: Boolean = false,
    onSendText: (String) -> Unit = {},
    onTyping: () -> Unit = {},
    onSendFile: (Uri, String) -> Unit = { _, _ -> },
    onSendEditedPhoto: (Uri, String, Boolean) -> Unit = { _, _, _ -> },
    onSendLocation: (Double, Double, String, String, Int) -> Unit = { _, _, _, _, _ -> },
    onSendVoiceNote: (Uri, Int) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var showAttachments by remember { mutableStateOf(false) }
    var forceShowActionIcons by remember { mutableStateOf(false) }

    var prevEditingKey by remember { mutableStateOf("") }
    LaunchedEffect(editingSeedKey) {
        if (editingSeedKey.isNotEmpty()) {
            text = editingSeedText
            forceShowActionIcons = false
        } else if (prevEditingKey.isNotEmpty()) {
            text = ""
        }
        prevEditingKey = editingSeedKey
    }

    // Voice Note Recording State
    var isRecording by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var mediaRecorderRef by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFileRef by remember { mutableStateOf<File?>(null) }

    fun stopAndReleaseRecorder(saveAndSend: Boolean) {
        val rec = mediaRecorderRef
        val outFile = recordedFileRef
        val dur = recordingSeconds.coerceAtLeast(1)
        mediaRecorderRef = null
        isRecording = false
        recordingSeconds = 0
        try {
            rec?.stop()
        } catch (_: Exception) {}
        try {
            rec?.reset()
            rec?.release()
        } catch (_: Exception) {}

        if (saveAndSend && outFile != null && outFile.exists() && outFile.length() > 512L) {
            onSendVoiceNote(Uri.fromFile(outFile), dur)
        } else {
            try { outFile?.delete() } catch (_: Exception) {}
            if (saveAndSend) {
                Toast.makeText(context, "التسجيل الصوتي قصير جداً", Toast.LENGTH_SHORT).show()
            }
        }
        recordedFileRef = null
    }

    fun startVoiceRecording() {
        if (isRecording) return
        try {
            val dir = File(context.cacheDir, "voice_notes").apply { mkdirs() }
            val outFile = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            @Suppress("DEPRECATION")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96000)
                setAudioSamplingRate(44100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            mediaRecorderRef = recorder
            recordedFileRef = outFile
            recordingSeconds = 0
            isRecording = true
        } catch (e: Exception) {
            try { mediaRecorderRef?.release() } catch (_: Exception) {}
            mediaRecorderRef = null
            recordedFileRef = null
            isRecording = false
            Toast.makeText(context, "تعذر تشغيل الميكروفون للتسجيل", Toast.LENGTH_SHORT).show()
        }
    }

    val recordAudioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceRecording()
        } else {
            Toast.makeText(context, "يرجى منح إذن الميكروفون للتسجيل الصوتي", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (isRecording) {
                delay(1000L)
                if (isRecording) recordingSeconds++
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                mediaRecorderRef?.stop()
            } catch (_: Exception) {}
            try {
                mediaRecorderRef?.release()
            } catch (_: Exception) {}
            mediaRecorderRef = null
        }
    }

    // Image editing dialog state
    var selectedImageForEditing by remember { mutableStateOf<Uri?>(null) }
    // Captured camera photo review state (تعديل / إرسال)
    var capturedPhotoForReview by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    // Location sharing dialog state
    var showLocationDialog by remember { mutableStateOf(false) }

    // Direct Camera Capture Launcher (TakePicture -> FileProvider)
    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        val uri = pendingCameraUri
        if (success && uri != null && file != null && file.exists() && file.length() > 0L) {
            capturedPhotoForReview = uri
        } else {
            try { file?.delete() } catch (_: Exception) {}
        }
        pendingCameraFile = null
        pendingCameraUri = null
    }

    fun launchPhoneCamera() {
        try {
            val dir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
            val photoFile = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            val photoUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            pendingCameraFile = photoFile
            pendingCameraUri = photoUri
            takePictureLauncher.launch(photoUri)
        } catch (e: Exception) {
            Toast.makeText(context, "تعذر فتح كاميرا الهاتف", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchPhoneCamera()
        } else {
            Toast.makeText(context, "يرجى منح إذن الكاميرا لالتقاط الصور", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestAndOpenCamera() {
        showAttachments = false
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            launchPhoneCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Launcher for general files & media
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val mimeType = context.contentResolver.getType(uri) ?: "*/*"
            if (mimeType.startsWith("image/")) {
                selectedImageForEditing = uri
            } else {
                onSendFile(uri, mimeType)
            }
            showAttachments = false
        }
    }

    // Direct Image Picker with Image Editor
    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedImageForEditing = uri
            showAttachments = false
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val rotation by animateFloatAsState(
        targetValue = if (showAttachments) 45f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "plus_rotation"
    )

    // 0. Captured Camera Photo Review Dialog (تعديل / إرسال)
    if (capturedPhotoForReview != null) {
        val capturedUri = capturedPhotoForReview!!
        CapturedPhotoReviewDialog(
            imageUri = capturedUri,
            onDismiss = { capturedPhotoForReview = null },
            onRetake = {
                capturedPhotoForReview = null
                requestAndOpenCamera()
            },
            onEdit = {
                capturedPhotoForReview = null
                selectedImageForEditing = capturedUri
            },
            onSend = {
                capturedPhotoForReview = null
                onSendEditedPhoto(capturedUri, "", false)
            }
        )
    }

    // 1. Image Editor Modal if user picked a photo or chose "تعديل"
    if (selectedImageForEditing != null) {
        ImageEditorDialog(
            imageUri = selectedImageForEditing!!,
            onDismiss = { selectedImageForEditing = null },
            onSendEditedImage = { editedUri, caption, isViewTwice ->
                selectedImageForEditing = null
                onSendEditedPhoto(editedUri, caption, isViewTwice)
            }
        )
    }

    // 2. Real Location Dialog
    if (showLocationDialog) {
        RealLocationShareDialog(
            onDismiss = { showLocationDialog = false },
            onSendLocation = { lat, lng, addr, dist, dur ->
                showLocationDialog = false
                onSendLocation(lat, lng, addr, dist, dur)
            }
        )
    }

    var showEmojiPicker by remember { mutableStateOf(false) }
    val showAllLeftActions = text.isEmpty() || forceShowActionIcons

    val tokens = appTokens()
    val messengerBlue = tokens.primary
    val messengerPillBg = if (tokens.isBlueGlass) tokens.pillBg else tokens.surfaceVariant
    val barBg = if (tokens.isBlueGlass) Color(0xF0F6FAFF) else tokens.surface
    val quickEmojis = remember { listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥", "👏", "🥰", "🤝", "🌹", "💯") }
    val sendOnEnterEnabled = com.almahala.netplay.AppSettingsManager.isSendOnEnterState.value
    val chatFontSp = com.almahala.netplay.AppSettingsManager.chatFontSizeState.value.coerceIn(12f, 24f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(barBg)
            .border(
                width = 0.6.dp,
                color = if (tokens.isBlueGlass) Color.White.copy(alpha = 0.9f) else tokens.border,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            )
            .navigationBarsPadding()
            .imePadding()
    ) {
        if (showEmojiPicker && !isRecording) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (tokens.isBlueGlass) tokens.primarySoft.copy(alpha = 0.5f) else tokens.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                quickEmojis.forEach { emoji ->
                    Text(
                        text = emoji,
                        fontSize = 22.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                text += emoji
                                onTyping()
                            }
                            .padding(horizontal = 2.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            if (isRecording) {
                val pulseTransition = rememberInfiniteTransition(label = "rec_pulse")
                val dotAlpha by pulseTransition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(600, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "rec_alpha"
                )
                val mins = recordingSeconds / 60
                val secs = recordingSeconds % 60
                val timeStr = String.format("%02d:%02d", mins, secs)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFFFEF2F2), RoundedCornerShape(24.dp))
                        .border(1.dp, Color(0xFFFECACA), RoundedCornerShape(24.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFEE2E2), CircleShape)
                            .clickable { stopAndReleaseRecorder(saveAndSend = false) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "إلغاء التسجيل",
                            tint = Color(0xFFDC2626),
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .alpha(dotAlpha)
                                .background(Color(0xFFEF4444), CircleShape)
                        )
                        Text(
                            text = "جاري التسجيل الصوتي • $timeStr",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFFDC2626)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(messengerBlue, CircleShape)
                            .clickable { stopAndReleaseRecorder(saveAndSend = true) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "إرسال التسجيل",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // 1. Messenger Actions on Start/Right edge (+, Camera, Gallery, Mic)
                    if (showAllLeftActions) {
                        IconButton(
                            onClick = {
                                coroutineScope.launch {
                                    if (showAttachments) {
                                        sheetState.hide()
                                        showAttachments = false
                                    } else {
                                        showAttachments = true
                                    }
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddCircle,
                                contentDescription = "مرفقات",
                                tint = messengerBlue,
                                modifier = Modifier
                                    .size(25.dp)
                                    .rotate(rotation)
                            )
                        }

                        IconButton(
                            onClick = { requestAndOpenCamera() },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "التقاط صورة",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }

                        IconButton(
                            onClick = { photoPickerLauncher.launch("image/*") },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = "معرض الصور",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    startVoiceRecording()
                                } else {
                                    recordAudioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "تسجيل صوتي",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    } else {
                        IconButton(
                            onClick = { forceShowActionIcons = true },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "إظهار الأدوات",
                                tint = messengerBlue,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    // 2. Center Glass Pill Input ("رسالة" + smiley button)
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(messengerPillBg, RoundedCornerShape(22.dp))
                            .border(1.dp, tokens.border.copy(alpha = if (tokens.isBlueGlass) 0.85f else 0.6f), RoundedCornerShape(22.dp))
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                if (it.isNotEmpty()) forceShowActionIcons = false
                                onTyping()
                            },
                            modifier = Modifier.weight(1f),
                            singleLine = sendOnEnterEnabled,
                            maxLines = if (sendOnEnterEnabled) 1 else 4,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                imeAction = if (sendOnEnterEnabled) androidx.compose.ui.text.input.ImeAction.Send else androidx.compose.ui.text.input.ImeAction.Default
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                onSend = {
                                    if (sendOnEnterEnabled) {
                                        val trimmed = text.trim()
                                        if (trimmed.isNotEmpty()) {
                                            onSendText(trimmed)
                                            text = ""
                                            forceShowActionIcons = false
                                            showEmojiPicker = false
                                        }
                                    }
                                }
                            ),
                            textStyle = TextStyle(
                                fontSize = chatFontSp.sp,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary
                            ),
                            cursorBrush = SolidColor(messengerBlue),
                            decorationBox = { innerTextField ->
                                if (text.isEmpty()) {
                                    Text(
                                        text = "رسالة",
                                        color = tokens.textSecondary,
                                        fontSize = 15.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                                innerTextField()
                            }
                        )

                        Spacer(modifier = Modifier.width(4.dp))

                        IconButton(
                            onClick = { showEmojiPicker = !showEmojiPicker },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.EmojiEmotions,
                                contentDescription = "رموز تعبيرية",
                                tint = messengerBlue,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // 3. Thumbs Up (empty) OR Send/Save (typing or editing)
                    var lastSendTimestamp by remember { mutableLongStateOf(0L) }
                    if (text.isNotBlank()) {
                        IconButton(
                            onClick = {
                                val now = System.currentTimeMillis()
                                if (now - lastSendTimestamp > 300L) {
                                    lastSendTimestamp = now
                                    val trimmed = text.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onSendText(trimmed)
                                        text = ""
                                        forceShowActionIcons = false
                                        showEmojiPicker = false
                                    }
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (isEditingMode) Icons.Default.CheckCircle else Icons.Default.Send,
                                contentDescription = if (isEditingMode) "حفظ التعديل" else "إرسال",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    } else if (!isEditingMode) {
                        IconButton(
                            onClick = {
                                val now = System.currentTimeMillis()
                                if (now - lastSendTimestamp > 300L) {
                                    lastSendTimestamp = now
                                    onSendText("👍")
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ThumbUp,
                                contentDescription = "إعجاب",
                                tint = messengerBlue,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAttachments) {
        ModalBottomSheet(
            onDismissRequest = { showAttachments = false },
            sheetState = sheetState,
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(vertical = 10.dp)
                        .width(42.dp)
                        .height(4.dp)
                        .background(tokens.borderStrong, CircleShape)
                )
            }
        ) {
            com.almahala.netplay.AppSettingsManager.EnforceSecureDialogWindow()
            AttachmentGrid(
                onPickPhoto = {
                    showAttachments = false
                    photoPickerLauncher.launch("image/*")
                },
                onTakeCamera = {
                    requestAndOpenCamera()
                },
                onPickDocument = {
                    showAttachments = false
                    fileLauncher.launch("*/*")
                },
                onPickAudio = {
                    showAttachments = false
                    fileLauncher.launch("audio/*")
                },
                onOpenLocation = {
                    showAttachments = false
                    showLocationDialog = true
                },
                onDismiss = { showAttachments = false }
            )
        }
    }
}

@Composable
fun AttachmentGrid(
    onPickPhoto: () -> Unit = {},
    onTakeCamera: () -> Unit = {},
    onPickDocument: () -> Unit = {},
    onPickAudio: () -> Unit = {},
    onOpenLocation: () -> Unit = {},
    onDismiss: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = appTokens()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text(
            text = "إرفاق ومشاركة",
            fontFamily = TajawalFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
            color = tokens.textPrimary,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            AttachmentIcon("معرض الصور", Color(0xFFEFF6FF), Color(0xFF2563EB), Icons.Default.InsertPhoto) {
                onPickPhoto()
            }
            AttachmentIcon("الكاميرا", Color(0xFFFEF3C7), Color(0xFFD97706), Icons.Default.CameraAlt) {
                onTakeCamera()
            }
            AttachmentIcon("مستند وملف", Color(0xFFECFDF5), Color(0xFF059669), Icons.Default.InsertDriveFile) {
                onPickDocument()
            }
            AttachmentIcon("تسجيل صوتي", Color(0xFFEFF6FF), Color(0xFF3B82F6), Icons.Default.Mic) {
                onPickAudio()
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            AttachmentIcon("الموقع الجغرافي", Color(0xFFFDF2F8), Color(0xFFDB2777), Icons.Default.LocationOn) {
                onOpenLocation()
            }
            AttachmentIcon("جهة اتصال", Color(0xFFF0FDF4), Color(0xFF16A34A), Icons.Default.Person) {
                Toast.makeText(context, "مشاركة جهة اتصال", Toast.LENGTH_SHORT).show()
                onDismiss()
            }
            AttachmentIcon("تصويت سريع", Color(0xFFF5F3FF), Color(0xFF7C3AED), Icons.Default.Poll) {
                Toast.makeText(context, "إنشاء استطلاع رأي", Toast.LENGTH_SHORT).show()
                onDismiss()
            }
            AttachmentIcon("غرفة لعب", Color(0xFFFFF1F2), Color(0xFFE11D48), Icons.Default.SportsEsports) {
                Toast.makeText(context, "دعوة لغرفة اللعب", Toast.LENGTH_SHORT).show()
                onDismiss()
            }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
fun AttachmentIcon(
    label: String,
    bgTint: Color,
    iconTint: Color,
    icon: ImageVector,
    onClick: () -> Unit = {}
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .background(bgTint, CircleShape)
                .border(1.dp, iconTint.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            color = appTokens().textPrimary,
            fontFamily = TajawalFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CapturedPhotoReviewDialog(
    imageUri: Uri,
    onDismiss: () -> Unit,
    onRetake: () -> Unit,
    onEdit: () -> Unit,
    onSend: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1220))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar: Close & Retake
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(42.dp)
                        .background(Color.White.copy(alpha = 0.14f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                }

                Text(
                    text = "معاينة الصورة الملتقطة",
                    color = Color.White,
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )

                IconButton(
                    onClick = onRetake,
                    modifier = Modifier
                        .size(42.dp)
                        .background(Color.White.copy(alpha = 0.14f), CircleShape)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "إعادة التقاط", tint = Color.White)
                }
            }

            // Captured photo preview
            AsyncImage(
                model = imageUri,
                contentDescription = "الصورة الملتقطة",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 68.dp, bottom = 96.dp, start = 12.dp, end = 12.dp)
                    .clip(RoundedCornerShape(18.dp)),
                contentScale = ContentScale.Fit
            )

            // Bottom action bar: تعديل & إرسال
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color(0xFF0F172A))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تعديل",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                Button(
                    onClick = onSend,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "إرسال",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Color.White
                    )
                }
            }
        }
    }
}
