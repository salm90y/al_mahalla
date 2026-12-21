package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.model.FriendItem
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

private val storyFontStyles = listOf("عادي", "عريض", "مائل", "عنوان")

@Composable
fun StoriesCameraScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = appTokens()

    val currentUser = remember { UserManager.getCurrentUser(context) }
    val myUserId = currentUser?.id?.ifBlank { CloudflareClient.getCurrentUserId(context) }
        ?: CloudflareClient.getCurrentUserId(context)
    val myUserName = currentUser?.fullName?.ifBlank { currentUser.username }
        ?: AppSettingsManager.userNameState.value.ifBlank { "أنا" }
    val myAvatarUrl = currentUser?.avatar?.ifBlank { AppSettingsManager.userAvatarState.value }
        ?: AppSettingsManager.userAvatarState.value

    val rev = StoryManager.storyRevision
    var allGroups by remember(rev) { mutableStateOf(StoryManager.getStoriesGroupedByUser(context)) }
    var friendsList by remember { mutableStateOf<List<FriendItem>>(CloudflareClient.getLocalFriends(context)) }

    var showTextComposer by remember { mutableStateOf(false) }
    var showVoiceRecorder by remember { mutableStateOf(false) }
    var pendingAudioUri by remember { mutableStateOf<Uri?>(null) }
    var pendingAudioTitle by remember { mutableStateOf("") }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPhotoCaption by remember { mutableStateOf("") }
    var isUploadingStory by remember { mutableStateOf(false) }
    var showAddChooserSheet by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var viewingGroup by remember { mutableStateOf<StoryUserGroup?>(null) }
    var showViewedExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        CloudflareClient.getFriendsList(context) { friends ->
            if (friends.isNotEmpty()) friendsList = friends
        }
    }

    LaunchedEffect(rev) {
        allGroups = StoryManager.getStoriesGroupedByUser(context)
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingPhotoUri = uri
            pendingPhotoCaption = ""
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingAudioUri = uri
            pendingAudioTitle = resolveDisplayFileName(context, uri).ifBlank { "مقطع صوتي" }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        if (bitmap != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
                    val file = File(dir, "story_cam_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(file).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                    }
                    withContext(Dispatchers.Main) {
                        pendingPhotoUri = Uri.fromFile(file)
                        pendingPhotoCaption = ""
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "تعذر حفظ الصورة الملتقطة", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching { cameraLauncher.launch(null) }
                .onFailure {
                    Toast.makeText(context, "تعذر فتح الكاميرا", Toast.LENGTH_SHORT).show()
                }
        } else {
            Toast.makeText(context, "يرجى السماح بصلاحية الكاميرا لالتقاط صورة", Toast.LENGTH_SHORT).show()
        }
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showVoiceRecorder = true
        } else {
            Toast.makeText(context, "يرجى السماح بصلاحية الميكروفون لتسجيل حالة صوتية", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchCameraSafely() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            runCatching { cameraLauncher.launch(null) }
                .onFailure {
                    Toast.makeText(context, "تعذر فتح الكاميرا", Toast.LENGTH_SHORT).show()
                }
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun launchVoiceRecorderSafely() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            showVoiceRecorder = true
        } else {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun isMine(group: StoryUserGroup): Boolean {
        return (myUserId.isNotBlank() && group.userId.equals(myUserId, ignoreCase = true)) ||
            (myUserName.isNotBlank() && group.userName.equals(myUserName, ignoreCase = true))
    }

    val myGroup = allGroups.firstOrNull { isMine(it) }
    val otherGroups = allGroups.filterNot { isMine(it) }
    val recentUpdates = otherGroups.filter { it.hasUnviewed }
    val viewedUpdates = otherGroups.filterNot { it.hasUnviewed }
    val currentPrivacy = remember(rev) { StoryManager.getPrivacyMode(context) }
    val currentAudience = remember(rev) {
        StoryAudienceSelection(
            mode = StoryManager.getPrivacyMode(context),
            excludedIds = StoryManager.getPrivacyExcludedIds(context),
            onlyIds = StoryManager.getPrivacyOnlyIds(context)
        )
    }

    fun copyAndUploadAudioSync(uri: Uri): String {
        var localSavedUri = uri.toString()
        var audioBytes: ByteArray? = null
        try {
            val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
            val localFile = File(dir, "story_audio_${System.currentTimeMillis()}.m4a")
            val inputStream = if (uri.scheme == "file") {
                uri.path?.let { File(it).inputStream() }
            } else {
                context.contentResolver.openInputStream(uri)
            }
            inputStream?.use { input ->
                FileOutputStream(localFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (localFile.exists() && localFile.length() > 0L) {
                localSavedUri = Uri.fromFile(localFile).toString()
                if (localFile.length() <= 8 * 1024 * 1024L) {
                    audioBytes = localFile.readBytes()
                }
            }
        } catch (_: Exception) {}

        var finalAudioUrl = localSavedUri
        if (audioBytes != null && audioBytes!!.isNotEmpty()) {
            val latch = java.util.concurrent.CountDownLatch(1)
            CloudflareClient.uploadMedia(
                context = context,
                bytes = audioBytes!!,
                fileName = "story_audio_${System.currentTimeMillis()}.m4a",
                mimeType = "audio/mp4"
            ) { remoteUrl ->
                if (!remoteUrl.isNullOrBlank()) {
                    finalAudioUrl = remoteUrl
                }
                latch.countDown()
            }
            runCatching { latch.await(15, java.util.concurrent.TimeUnit.SECONDS) }
        }
        return finalAudioUrl
    }

    fun publishPhotoStory(
        uri: Uri,
        caption: String,
        strokes: List<StoryDrawStroke> = emptyList(),
        texts: List<StoryTextOverlay> = emptyList(),
        emojis: List<StoryEmojiOverlay> = emptyList(),
        musicUri: Uri? = null,
        musicTitle: String = "",
        audience: StoryAudienceSelection = currentAudience
    ) {
        if (isUploadingStory) return
        isUploadingStory = true
        scope.launch(Dispatchers.IO) {
            var localSavedUri = uri.toString()
            var compressedBytes: ByteArray? = null
            try {
                val hasEdits = strokes.isNotEmpty() || texts.isNotEmpty() || emojis.isNotEmpty()
                if (hasEdits) {
                    val bakedFile = renderEditedPhotoToFile(
                        context = context,
                        sourceUri = uri,
                        strokes = strokes,
                        texts = texts,
                        emojis = emojis
                    )
                    if (bakedFile != null && bakedFile.exists()) {
                        compressedBytes = bakedFile.readBytes()
                        localSavedUri = Uri.fromFile(bakedFile).toString()
                    }
                }
                if (compressedBytes == null) {
                    val bmp = decodeOrientedBitmap(context, uri, 1280)
                    if (bmp != null) {
                        val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
                        val localFile = File(dir, "story_${System.currentTimeMillis()}.jpg")
                        val baos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 86, baos)
                        bmp.recycle()
                        compressedBytes = baos.toByteArray()
                        FileOutputStream(localFile).use { it.write(compressedBytes) }
                        localSavedUri = Uri.fromFile(localFile).toString()
                    }
                }
            } catch (_: Exception) {}

            var finalMediaUrl = localSavedUri
            if (compressedBytes != null && compressedBytes!!.isNotEmpty()) {
                val latch = java.util.concurrent.CountDownLatch(1)
                CloudflareClient.uploadMedia(
                    context = context,
                    bytes = compressedBytes!!,
                    fileName = "story_${System.currentTimeMillis()}.jpg",
                    mimeType = "image/jpeg"
                ) { remoteUrl ->
                    if (!remoteUrl.isNullOrBlank()) {
                        finalMediaUrl = remoteUrl
                    }
                    latch.countDown()
                }
                runCatching { latch.await(15, java.util.concurrent.TimeUnit.SECONDS) }
            }

            val finalMusicUrl = if (musicUri != null) copyAndUploadAudioSync(musicUri) else ""

            withContext(Dispatchers.Main) {
                StoryManager.saveStory(
                    context = context,
                    userId = myUserId,
                    userName = myUserName,
                    avatarUrl = myAvatarUrl,
                    mediaUrl = finalMediaUrl,
                    caption = caption.trim(),
                    type = StoryType.PHOTO,
                    privacyMode = audience.mode,
                    musicUrl = finalMusicUrl,
                    musicTitle = if (finalMusicUrl.isNotBlank()) musicTitle.ifBlank { "موسيقى" } else "",
                    excludedIds = if (audience.mode == StoryPrivacyMode.EXCEPT) audience.excludedIds.toList() else emptyList(),
                    allowedIds = if (audience.mode == StoryPrivacyMode.ONLY) audience.onlyIds.toList() else emptyList()
                )
                isUploadingStory = false
                pendingPhotoUri = null
                pendingPhotoCaption = ""
                Toast.makeText(context, "تم نشر حالتك بنجاح", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun publishTextStory(
        text: String,
        bgIndex: Int,
        fontIndex: Int,
        musicUri: Uri?,
        musicTitle: String,
        audience: StoryAudienceSelection
    ) {
        if (isUploadingStory) return
        if (musicUri == null) {
            StoryManager.saveStory(
                context = context,
                userId = myUserId,
                userName = myUserName,
                avatarUrl = myAvatarUrl,
                mediaUrl = "",
                caption = text.trim(),
                type = StoryType.TEXT,
                bgStyleIndex = bgIndex,
                fontStyleIndex = fontIndex,
                privacyMode = audience.mode,
                excludedIds = if (audience.mode == StoryPrivacyMode.EXCEPT) audience.excludedIds.toList() else emptyList(),
                allowedIds = if (audience.mode == StoryPrivacyMode.ONLY) audience.onlyIds.toList() else emptyList()
            )
            showTextComposer = false
            Toast.makeText(context, "تم نشر حالتك النصية", Toast.LENGTH_SHORT).show()
            return
        }
        isUploadingStory = true
        scope.launch(Dispatchers.IO) {
            val finalMusicUrl = copyAndUploadAudioSync(musicUri)
            withContext(Dispatchers.Main) {
                StoryManager.saveStory(
                    context = context,
                    userId = myUserId,
                    userName = myUserName,
                    avatarUrl = myAvatarUrl,
                    mediaUrl = "",
                    caption = text.trim(),
                    type = StoryType.TEXT,
                    bgStyleIndex = bgIndex,
                    fontStyleIndex = fontIndex,
                    privacyMode = audience.mode,
                    musicUrl = finalMusicUrl,
                    musicTitle = musicTitle.ifBlank { "موسيقى" },
                    excludedIds = if (audience.mode == StoryPrivacyMode.EXCEPT) audience.excludedIds.toList() else emptyList(),
                    allowedIds = if (audience.mode == StoryPrivacyMode.ONLY) audience.onlyIds.toList() else emptyList()
                )
                isUploadingStory = false
                showTextComposer = false
                Toast.makeText(context, "تم نشر حالتك النصية مع الموسيقى", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun publishAudioStory(
        uri: Uri,
        title: String,
        bgIndex: Int,
        audience: StoryAudienceSelection = currentAudience
    ) {
        if (isUploadingStory) return
        isUploadingStory = true
        scope.launch(Dispatchers.IO) {
            val finalMediaUrl = copyAndUploadAudioSync(uri)
            withContext(Dispatchers.Main) {
                StoryManager.saveStory(
                    context = context,
                    userId = myUserId,
                    userName = myUserName,
                    avatarUrl = myAvatarUrl,
                    mediaUrl = finalMediaUrl,
                    caption = title.trim().ifBlank { "حالة صوتية" },
                    type = StoryType.AUDIO,
                    bgStyleIndex = bgIndex,
                    privacyMode = audience.mode,
                    excludedIds = if (audience.mode == StoryPrivacyMode.EXCEPT) audience.excludedIds.toList() else emptyList(),
                    allowedIds = if (audience.mode == StoryPrivacyMode.ONLY) audience.onlyIds.toList() else emptyList()
                )
                isUploadingStory = false
                pendingAudioUri = null
                pendingAudioTitle = ""
                showVoiceRecorder = false
                Toast.makeText(context, "تم نشر حالتك الصوتية", Toast.LENGTH_SHORT).show()
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(if (tokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
                .statusBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 1. Minimalist Reference Header (Title "الحالة" + soft glass Lock privacy icon)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "الحالة",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Normal,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textPrimary
                    )

                    Surface(
                        onClick = { showPrivacyDialog = true },
                        shape = CircleShape,
                        color = if (tokens.isBlueGlass) Color.White.copy(alpha = 0.78f) else tokens.surface,
                        border = BorderStroke(1.dp, tokens.border),
                        shadowElevation = if (tokens.isBlueGlass) 2.dp else 0.dp,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "خصوصية الحالة",
                                tint = tokens.textPrimary.copy(alpha = 0.82f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 110.dp)
                ) {
                    // 2. My Status Row (حالتي) — clean, airy row matching reference
                    item {
                        val myLatestStory = myGroup?.stories?.lastOrNull()
                        val myViewedFlags = myGroup?.stories?.map { false } ?: emptyList()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (myGroup != null) {
                                        viewingGroup = myGroup
                                    } else {
                                        showAddChooserSheet = true
                                    }
                                }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.size(62.dp)) {
                                StoryAvatarRing(
                                    hasStory = myGroup != null,
                                    hasUnviewed = true,
                                    ringWidth = 2.4.dp,
                                    innerPadding = 2.4.dp,
                                    segmentCount = myGroup?.stories?.size ?: 1,
                                    segmentViewedFlags = myViewedFlags,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    if (myLatestStory != null) {
                                        StoryCircleThumbnail(
                                            story = myLatestStory,
                                            fallbackAvatarUrl = myAvatarUrl,
                                            userId = myUserId,
                                            userName = myUserName,
                                            sizeDp = 52
                                        )
                                    } else {
                                        StoryUserAvatar(
                                            avatarUrl = myAvatarUrl,
                                            userId = myUserId,
                                            userName = myUserName,
                                            sizeDp = 54
                                        )
                                    }
                                }
                                // Small '+' badge to quickly add a new status
                                if (myGroup == null) {
                                    Box(
                                        modifier = Modifier
                                            .size(21.dp)
                                            .align(Alignment.BottomEnd)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark))
                                            )
                                            .border(1.8.dp, Color.White, CircleShape)
                                            .clickable { showAddChooserSheet = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "إضافة حالة",
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "حالتي",
                                    fontSize = 16.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (myGroup != null) {
                                        formatReferenceStatusTime(myGroup.latestTimestamp)
                                    } else {
                                        "اضغط لإضافة حالة"
                                    },
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }

                    // 3. Recent Updates Section Header ("الحالات الحديثة")
                    if (recentUpdates.isNotEmpty()) {
                        item {
                            Text(
                                text = "الحالات الحديثة",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Light,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 10.dp)
                            )
                        }
                        items(recentUpdates, key = { "recent_${it.userKey}" }) { group ->
                            StoryUserRowCard(
                                context = context,
                                group = group,
                                onClick = { viewingGroup = group }
                            )
                        }
                    }

                    // 4. Collapsible Viewed Updates Row ("عرض X عناصر أخرى" matching reference)
                    if (viewedUpdates.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showViewedExpanded = !showViewedExpanded }
                                    .padding(horizontal = 22.dp, vertical = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (showViewedExpanded) {
                                        "إخفاء الحالات التي تمت مشاهدتها"
                                    } else {
                                        "عرض ${viewedUpdates.size} ${if (viewedUpdates.size == 1) "عنصر آخر" else if (viewedUpdates.size == 2) "عنصرين آخرين" else "عناصر أخرى"}"
                                    },
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary
                                )
                                Icon(
                                    imageVector = if (showViewedExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        if (showViewedExpanded) {
                            items(viewedUpdates, key = { "viewed_${it.userKey}" }) { group ->
                                StoryUserRowCard(
                                    context = context,
                                    group = group,
                                    onClick = { viewingGroup = group }
                                )
                            }
                        }
                    }

                    // 5. Minimalist Empty State when no friend statuses exist
                    if (recentUpdates.isEmpty() && viewedUpdates.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 54.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = tokens.primary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "لا توجد حالات حديثة حالياً",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "اضغط على حالتي أو زر الكاميرا لإضافة حالة جديدة",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            // Floating Quick Text & Camera FABs (WhatsApp style)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    onClick = { showTextComposer = true },
                    shape = CircleShape,
                    color = tokens.surface,
                    border = BorderStroke(1.2.dp, tokens.borderStrong),
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "حالة نصية",
                            tint = tokens.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .shadow(10.dp, CircleShape, ambientColor = tokens.primary, spotColor = tokens.primary)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark)))
                        .border(1.5.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                        .clickable { showAddChooserSheet = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoCamera,
                        contentDescription = "إضافة حالة",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }

    // Add Story Bottom Sheet (Blue Glass WhatsApp-inspired picker without Layout/مخطط)
    if (showAddChooserSheet) {
        AddStoryPickerBottomSheet(
            onDismiss = { showAddChooserSheet = false },
            onSelectText = {
                showAddChooserSheet = false
                showTextComposer = true
            },
            onSelectMusic = {
                showAddChooserSheet = false
                audioPicker.launch("audio/*")
            },
            onSelectVoice = {
                showAddChooserSheet = false
                launchVoiceRecorderSafely()
            },
            onOpenCamera = {
                showAddChooserSheet = false
                launchCameraSafely()
            },
            onOpenSystemGallery = {
                showAddChooserSheet = false
                galleryPicker.launch("image/*")
            },
            onSelectPhoto = { uri ->
                showAddChooserSheet = false
                pendingPhotoUri = uri
                pendingPhotoCaption = ""
            }
        )
    }

    // Full WhatsApp-Style Photo Story Editor (Draw, Text Overlays, Emojis, Music, Privacy)
    pendingPhotoUri?.let { uri ->
        PhotoStoryEditorDialog(
            photoUri = uri,
            friends = friendsList,
            initialAudience = currentAudience,
            isUploading = isUploadingStory,
            onDismiss = { if (!isUploadingStory) pendingPhotoUri = null },
            onResolveFileName = { ctx, u -> resolveDisplayFileName(ctx, u) },
            onPublish = { caption, strokes, texts, emojis, musicUri, musicTitle, audience ->
                publishPhotoStory(
                    uri = uri,
                    caption = caption,
                    strokes = strokes,
                    texts = texts,
                    emojis = emojis,
                    musicUri = musicUri,
                    musicTitle = musicTitle,
                    audience = audience
                )
            }
        )
    }

    // Text Status Composer Dialog (WhatsApp style with gradients, fonts, MUSIC & privacy)
    if (showTextComposer) {
        TextStoryComposerDialog(
            friends = friendsList,
            initialAudience = currentAudience,
            isUploading = isUploadingStory,
            onDismiss = { if (!isUploadingStory) showTextComposer = false },
            onPublish = { text, bgIndex, fontIndex, musicUri, musicTitle, audience ->
                publishTextStory(text, bgIndex, fontIndex, musicUri, musicTitle, audience)
            }
        )
    }

    // Music / Audio File Status Composer Dialog
    pendingAudioUri?.let { uri ->
        AudioStoryPublishDialog(
            audioUri = uri,
            initialTitle = pendingAudioTitle,
            friends = friendsList,
            initialAudience = currentAudience,
            isUploading = isUploadingStory,
            onDismiss = {
                if (!isUploadingStory) {
                    pendingAudioUri = null
                    pendingAudioTitle = ""
                }
            },
            onPublish = { title, bgIndex, audience ->
                publishAudioStory(uri, title, bgIndex, audience)
            }
        )
    }

    // Voice Recording Status Dialog
    if (showVoiceRecorder) {
        VoiceStoryRecorderDialog(
            friends = friendsList,
            initialAudience = currentAudience,
            isUploading = isUploadingStory,
            onDismiss = {
                if (!isUploadingStory) showVoiceRecorder = false
            },
            onPublish = { recordedUri, title, bgIndex, audience ->
                publishAudioStory(recordedUri, title, bgIndex, audience)
            }
        )
    }

    // Privacy Settings Dialog
    if (showPrivacyDialog) {
        StoryPrivacyDialog(
            friends = friendsList,
            onDismiss = { showPrivacyDialog = false }
        )
    }

    // Full-Screen Story Viewer
    viewingGroup?.let { group ->
        val isOwn = isMine(group)
        WhatsAppStoryViewerDialog(
            stories = group.stories,
            isOwnStory = isOwn,
            viewerName = myUserName,
            onDismiss = { viewingGroup = null },
            onDeleteStory = { storyId ->
                StoryManager.deleteStory(context, storyId)
                val updated = StoryManager.getStoriesForUser(context, group.userId, group.userName)
                if (updated.isEmpty()) {
                    viewingGroup = null
                } else {
                    viewingGroup = group.copy(stories = updated)
                }
                Toast.makeText(context, "تم حذف الحالة", Toast.LENGTH_SHORT).show()
            },
            onSendReply = { story, replyText ->
                if (replyText.isNotBlank() && story.userId.isNotBlank()) {
                    CloudflareClient.sendCloudflareMessage(
                        context = context,
                        receiverId = story.userId,
                        text = replyText.trim(),
                        type = "text",
                        replyToId = story.id,
                        replyToSender = "حالة • ${story.userName.ifBlank { "مستخدم" }}",
                        replyToText = StoryManager.summarizeStoryForReply(story),
                        replyToType = StoryManager.encodeStoryReplyType(story)
                    ) { ok, _ ->
                        Toast.makeText(
                            context,
                            if (ok) "تم إرسال ردك على حالة ${story.userName}" else "تعذر إرسال الرد حالياً",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }
}

private fun formatReferenceStatusTime(timestampMs: Long): String {
    val now = System.currentTimeMillis()
    val diffMin = ((now - timestampMs) / 60_000L).coerceAtLeast(0L)
    if (diffMin < 1L) return "الآن"
    if (diffMin < 60L) return "قبل $diffMin دقيقة"
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = timestampMs }
    val hour24 = cal.get(java.util.Calendar.HOUR_OF_DAY)
    val minute = cal.get(java.util.Calendar.MINUTE)
    val amPm = if (hour24 < 12) "ص" else "م"
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    return String.format(java.util.Locale.ENGLISH, "%d:%02d %s", hour12, minute, amPm)
}

@Composable
private fun StoryCircleThumbnail(
    story: UserStory,
    fallbackAvatarUrl: String,
    userId: String,
    userName: String,
    sizeDp: Int
) {
    val context = LocalContext.current
    val tokens = appTokens()
    if (story.type == StoryType.TEXT) {
        val gradient = StoryManager.textGradients[story.bgStyleIndex.coerceIn(0, StoryManager.textGradients.lastIndex)]
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(gradient)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = story.caption.ifBlank { "حالة" }.take(18),
                color = Color.White,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                fontFamily = TajawalFontFamily,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(4.dp)
            )
        }
    } else if (story.type == StoryType.AUDIO) {
        val gradient = StoryManager.textGradients[story.bgStyleIndex.coerceIn(0, StoryManager.textGradients.lastIndex)]
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(gradient)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = story.caption,
                tint = Color.White,
                modifier = Modifier.size((sizeDp * 0.44f).dp)
            )
        }
    } else if (story.mediaUrl.isNotBlank()) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(story.mediaUrl)
                .crossfade(true)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .build(),
            contentDescription = userName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(tokens.primarySoft),
            error = {
                StoryUserAvatar(
                    avatarUrl = fallbackAvatarUrl,
                    userId = userId,
                    userName = userName,
                    sizeDp = sizeDp
                )
            }
        )
    } else {
        StoryUserAvatar(
            avatarUrl = fallbackAvatarUrl,
            userId = userId,
            userName = userName,
            sizeDp = sizeDp
        )
    }
}

@Composable
private fun StoryUserRowCard(
    context: android.content.Context,
    group: StoryUserGroup,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    val latestStory = group.stories.lastOrNull()
    val viewedFlags = remember(group.stories, StoryManager.storyRevision) {
        group.stories.map { StoryManager.isViewed(context, it.id) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(62.dp)) {
            StoryAvatarRing(
                hasStory = true,
                hasUnviewed = group.hasUnviewed,
                ringWidth = 2.4.dp,
                innerPadding = 2.4.dp,
                segmentCount = group.stories.size,
                segmentViewedFlags = viewedFlags,
                modifier = Modifier.fillMaxSize()
            ) {
                if (latestStory != null) {
                    StoryCircleThumbnail(
                        story = latestStory,
                        fallbackAvatarUrl = group.avatarUrl,
                        userId = group.userId,
                        userName = group.userName,
                        sizeDp = 52
                    )
                } else {
                    StoryUserAvatar(
                        avatarUrl = group.avatarUrl,
                        userId = group.userId,
                        userName = group.userName,
                        sizeDp = 52
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.userName.ifBlank { "مستخدم" },
                fontSize = 16.5.sp,
                fontWeight = FontWeight.Normal,
                fontFamily = TajawalFontFamily,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = formatReferenceStatusTime(group.latestTimestamp),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Light,
                fontFamily = TajawalFontFamily,
                color = tokens.textSecondary
            )
        }
    }
}

@Composable
private fun StoryUserAvatar(
    avatarUrl: String,
    userId: String,
    userName: String,
    sizeDp: Int
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val model = remember(avatarUrl, userId, userName) {
        CloudflareClient.resolveAvatarModel(context, avatarUrl, userId, userName)
    }
    val initial = userName.take(1).uppercase().ifEmpty { "ح" }
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(tokens.primarySoft),
        contentAlignment = Alignment.Center
    ) {
        if (model.toString().isNotBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(model)
                    .crossfade(true)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .build(),
                contentDescription = userName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                loading = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(initial, color = tokens.primary, fontFamily = TajawalFontFamily, fontSize = 16.sp)
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(initial, color = tokens.primary, fontFamily = TajawalFontFamily, fontSize = 16.sp)
                    }
                }
            )
        } else {
            Text(initial, color = tokens.primary, fontFamily = TajawalFontFamily, fontSize = 16.sp)
        }
    }
}

@Composable
private fun TextStoryComposerDialog(
    friends: List<FriendItem>,
    initialAudience: StoryAudienceSelection,
    isUploading: Boolean,
    onDismiss: () -> Unit,
    onPublish: (
        text: String,
        bgIndex: Int,
        fontIndex: Int,
        musicUri: Uri?,
        musicTitle: String,
        audience: StoryAudienceSelection
    ) -> Unit
) {
    val context = LocalContext.current
    var statusText by remember { mutableStateOf("") }
    var bgIndex by remember { mutableIntStateOf(0) }
    var fontIndex by remember { mutableIntStateOf(0) }
    var attachedMusicUri by remember { mutableStateOf<Uri?>(null) }
    var attachedMusicTitle by remember { mutableStateOf("") }
    var isMusicPlaying by remember { mutableStateOf(false) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var audience by remember { mutableStateOf(initialAudience) }
    var showPrivacyPicker by remember { mutableStateOf(false) }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            attachedMusicUri = uri
            attachedMusicTitle = resolveDisplayFileName(context, uri).ifBlank { "مقطع موسيقي" }
        }
    }

    DisposableEffect(attachedMusicUri) {
        var mp: MediaPlayer? = null
        val uri = attachedMusicUri
        if (uri != null) {
            runCatching {
                mp = MediaPlayer().apply {
                    setDataSource(context, uri)
                    isLooping = true
                    setOnPreparedListener { p ->
                        previewPlayer = p
                    }
                    prepareAsync()
                }
            }
        }
        onDispose {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            previewPlayer = null
            isMusicPlaying = false
        }
    }

    val gradients = StoryManager.textGradients
    val currentGradient = gradients[bgIndex % gradients.size]

    val textWeight = when (fontIndex % 4) {
        1 -> FontWeight.ExtraBold
        3 -> FontWeight.Bold
        else -> FontWeight.Normal
    }
    val textStyle = if (fontIndex % 4 == 2) FontStyle.Italic else FontStyle.Normal
    val fontSizeSp = if (fontIndex % 4 == 3) 34.sp else 27.sp

    Dialog(
        onDismissRequest = { if (!isUploading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(currentGradient))
            ) {
                // Top controls (Close, Music, Font, Palette)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (!isUploading) onDismiss() },
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color.Black.copy(alpha = 0.25f), CircleShape)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconButton(
                                onClick = { musicPicker.launch("audio/*") },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(
                                        if (attachedMusicUri != null) Color.White.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.25f),
                                        CircleShape
                                    )
                            ) {
                                Icon(
                                    Icons.Default.MusicNote,
                                    contentDescription = "إضافة موسيقى",
                                    tint = if (attachedMusicUri != null) currentGradient.first() else Color.White
                                )
                            }
                            Surface(
                                onClick = { fontIndex = (fontIndex + 1) % storyFontStyles.size },
                                shape = RoundedCornerShape(18.dp),
                                color = Color.Black.copy(alpha = 0.25f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Default.Title, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = storyFontStyles[fontIndex],
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                            IconButton(
                                onClick = { bgIndex = (bgIndex + 1) % gradients.size },
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(Color.Black.copy(alpha = 0.25f), CircleShape)
                            ) {
                                Icon(Icons.Default.Palette, contentDescription = "تغيير الخلفية", tint = Color.White)
                            }
                        }
                    }

                    // Attached Music Pill on Text Story
                    if (attachedMusicUri != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color.Black.copy(alpha = 0.34f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isMusicPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "معاينة",
                                        tint = Color.White,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable {
                                                previewPlayer?.let { mp ->
                                                    runCatching {
                                                        if (mp.isPlaying) {
                                                            mp.pause()
                                                            isMusicPlaying = false
                                                        } else {
                                                            mp.start()
                                                            isMusicPlaying = true
                                                        }
                                                    }
                                                }
                                            }
                                    )
                                    Text(
                                        text = attachedMusicTitle.ifBlank { "موسيقى مرفقة" },
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 180.dp)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "إزالة الموسيقى",
                                        tint = Color.White.copy(alpha = 0.8f),
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable {
                                                attachedMusicUri = null
                                                attachedMusicTitle = ""
                                            }
                                    )
                                }
                            }
                        }
                    }
                }

                // Centered Text Input
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BasicTextField(
                        value = statusText,
                        onValueChange = { if (it.length <= 320) statusText = it },
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = fontSizeSp,
                            fontWeight = textWeight,
                            fontStyle = textStyle,
                            fontFamily = TajawalFontFamily,
                            textAlign = TextAlign.Center,
                            lineHeight = (fontSizeSp.value + 10).sp
                        ),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.Center) {
                                if (statusText.isEmpty()) {
                                    Text(
                                        text = "اكتب حالتك هنا...",
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = fontSizeSp,
                                        fontWeight = FontWeight.Light,
                                        fontFamily = TajawalFontFamily,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }

                // Bottom Palette Strip, Privacy Chip & Publish Button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(gradients) { idx, colors ->
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(colors))
                                    .border(
                                        width = if (idx == bgIndex) 2.5.dp else 1.dp,
                                        color = if (idx == bgIndex) Color.White else Color.White.copy(alpha = 0.5f),
                                        shape = CircleShape
                                    )
                                    .clickable { bgIndex = idx }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { showPrivacyPicker = true },
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Black.copy(alpha = 0.3f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text(
                                    text = formatAudienceChipLabel(audience),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .shadow(8.dp, CircleShape)
                                .clip(CircleShape)
                                .background(if (statusText.isNotBlank() && !isUploading) Color.White else Color.White.copy(alpha = 0.4f))
                                .clickable(enabled = statusText.isNotBlank() && !isUploading) {
                                    onPublish(statusText, bgIndex, fontIndex, attachedMusicUri, attachedMusicTitle, audience)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isUploading) {
                                CircularProgressIndicator(
                                    color = currentGradient.first(),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Send,
                                    contentDescription = "نشر الحالة",
                                    tint = currentGradient.first(),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrivacyPicker) {
        StoryPrivacyDialog(
            friends = friends,
            initialAudience = audience,
            onDismiss = { showPrivacyPicker = false },
            onConfirmAudience = { chosen ->
                audience = chosen
                showPrivacyPicker = false
            }
        )
    }
}

@Composable
internal fun StoryPrivacyDialog(
    friends: List<FriendItem>,
    initialAudience: StoryAudienceSelection? = null,
    onDismiss: () -> Unit,
    onConfirmAudience: ((StoryAudienceSelection) -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = appTokens()
    var mode by remember { mutableStateOf(initialAudience?.mode ?: StoryManager.getPrivacyMode(context)) }
    var excluded by remember { mutableStateOf(initialAudience?.excludedIds ?: StoryManager.getPrivacyExcludedIds(context)) }
    var onlyIds by remember { mutableStateOf(initialAudience?.onlyIds ?: StoryManager.getPrivacyOnlyIds(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.dialogContainer,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "من يمكنه رؤية الحالة؟",
                fontFamily = TajawalFontFamily,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StoryPrivacyMode.values().forEach { item ->
                    val selected = mode == item
                    Surface(
                        onClick = { mode = item },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) tokens.primarySoft else tokens.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, if (selected) tokens.primary else tokens.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { mode = item },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = item.label,
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 14.sp,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = item.subtitle,
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Light,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }

                if (mode == StoryPrivacyMode.EXCEPT || mode == StoryPrivacyMode.ONLY) {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (friends.isEmpty()) {
                        Text(
                            text = "لا توجد جهات اتصال محفوظة بعد لتخصيص القائمة.",
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.5.sp,
                            color = tokens.textSecondary
                        )
                    } else {
                        Text(
                            text = if (mode == StoryPrivacyMode.EXCEPT) "اختر الأشخاص المستثنين:" else "اختر الأشخاص المسموح لهم فقط:",
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.5.sp,
                            color = tokens.textSecondary
                        )
                        LazyColumn(modifier = Modifier.heightIn(max = 170.dp)) {
                            items(friends, key = { it.id }) { f ->
                                val activeSet = if (mode == StoryPrivacyMode.EXCEPT) excluded else onlyIds
                                val isChecked = activeSet.contains(f.id)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (mode == StoryPrivacyMode.EXCEPT) {
                                                excluded = if (isChecked) excluded - f.id else excluded + f.id
                                            } else {
                                                onlyIds = if (isChecked) onlyIds - f.id else onlyIds + f.id
                                            }
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = {
                                            if (mode == StoryPrivacyMode.EXCEPT) {
                                                excluded = if (it) excluded + f.id else excluded - f.id
                                            } else {
                                                onlyIds = if (it) onlyIds + f.id else onlyIds - f.id
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = tokens.primary)
                                    )
                                    Text(
                                        text = f.name,
                                        fontFamily = TajawalFontFamily,
                                        fontSize = 13.5.sp,
                                        color = tokens.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            BlueGlassPrimaryButton(
                text = "حفظ",
                height = 40.dp,
                onClick = {
                    val chosen = StoryAudienceSelection(
                        mode = mode,
                        excludedIds = excluded,
                        onlyIds = onlyIds
                    )
                    if (onConfirmAudience != null) {
                        onConfirmAudience(chosen)
                    } else {
                        StoryManager.setPrivacyMode(context, mode)
                        StoryManager.setPrivacyExcludedIds(context, excluded)
                        StoryManager.setPrivacyOnlyIds(context, onlyIds)
                        Toast.makeText(context, "تم تحديث خصوصية الحالة", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
            }
        }
    )
}

/**
 * Full-Screen WhatsApp-Style Story Viewer Dialog (Photo + Text, segmented progress bar,
 * tap left/right navigation, hold to pause, reply bar, own-story delete & viewers list).
 */
@Composable
fun WhatsAppStoryViewerDialog(
    stories: List<UserStory>,
    isOwnStory: Boolean,
    viewerName: String = "",
    onDismiss: () -> Unit,
    onDeleteStory: ((String) -> Unit)? = null,
    onSendReply: ((UserStory, String) -> Unit)? = null
) {
    if (stories.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    val context = LocalContext.current
    var currentIndex by remember(stories.size) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, stories.lastIndex)
    val story = stories[safeIndex]

    var progress by remember(story.id) { mutableFloatStateOf(0f) }
    var isPaused by remember { mutableStateOf(false) }
    var replyText by remember(story.id) { mutableStateOf("") }
    var showViewersSheet by remember { mutableStateOf(false) }
    var isAudioPlaying by remember(story.id) { mutableStateOf(false) }
    var audioPlayer by remember(story.id) { mutableStateOf<MediaPlayer?>(null) }

    LaunchedEffect(story.id) {
        progress = 0f
        if (!isOwnStory) {
            StoryManager.markStoryViewed(context, story.id, viewerName)
        }
        val stepMs = 50L
        while (progress < 1f) {
            delay(stepMs)
            val activeAudioSource = when {
                story.type == StoryType.AUDIO -> story.mediaUrl
                story.musicUrl.isNotBlank() -> story.musicUrl
                else -> ""
            }
            val totalMs = if (activeAudioSource.isNotBlank()) {
                val dur = runCatching { audioPlayer?.duration ?: 0 }.getOrDefault(0).toLong()
                if (dur > 0L) dur.coerceIn(5000L, 30000L) else 15000L
            } else {
                5000L
            }
            if (!isPaused && !showViewersSheet && replyText.isEmpty()) {
                progress = (progress + stepMs.toFloat() / totalMs.toFloat()).coerceAtMost(1f)
            }
        }
        if (currentIndex < stories.lastIndex) {
            currentIndex++
        } else {
            onDismiss()
        }
    }

    val bgGradient = StoryManager.textGradients[story.bgStyleIndex % StoryManager.textGradients.size]
    val textWeight = when (story.fontStyleIndex % 4) {
        1 -> FontWeight.ExtraBold
        3 -> FontWeight.Bold
        else -> FontWeight.Normal
    }
    val textStyle = if (story.fontStyleIndex % 4 == 2) FontStyle.Italic else FontStyle.Normal
    val fontSizeSp = if (story.fontStyleIndex % 4 == 3) 34.sp else 27.sp
    val viewerAudioUrl = when {
        story.type == StoryType.AUDIO -> story.mediaUrl
        story.musicUrl.isNotBlank() -> story.musicUrl
        else -> ""
    }

    DisposableEffect(story.id) {
        var mp: MediaPlayer? = null
        if (viewerAudioUrl.isNotBlank()) {
            try {
                mp = MediaPlayer().apply {
                    setDataSource(context, Uri.parse(viewerAudioUrl))
                    if (story.type != StoryType.AUDIO) {
                        isLooping = true
                    }
                    setOnPreparedListener { player ->
                        audioPlayer = player
                        runCatching {
                            player.start()
                            isAudioPlaying = true
                        }
                    }
                    setOnCompletionListener {
                        isAudioPlaying = false
                    }
                    setOnErrorListener { _, _, _ ->
                        isAudioPlaying = false
                        true
                    }
                    prepareAsync()
                }
            } catch (_: Exception) {
                isAudioPlaying = false
            }
        }
        onDispose {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            audioPlayer = null
            isAudioPlaying = false
        }
    }

    LaunchedEffect(isPaused, showViewersSheet, replyText, story.id) {
        if (viewerAudioUrl.isNotBlank()) {
            val player = audioPlayer ?: return@LaunchedEffect
            if (isPaused || showViewersSheet) {
                runCatching {
                    if (player.isPlaying) {
                        player.pause()
                        isAudioPlaying = false
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = AppSettingsManager.composeSecurePolicy()
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (story.type == StoryType.TEXT || story.type == StoryType.AUDIO) {
                            Brush.linearGradient(bgGradient)
                        } else {
                            Brush.verticalGradient(listOf(Color(0xFF070C16), Color(0xFF0F172A)))
                        }
                    )
                    .pointerInput(currentIndex, stories.size) {
                        detectTapGestures(
                            onPress = {
                                isPaused = true
                                tryAwaitRelease()
                                isPaused = false
                            },
                            onTap = { offset ->
                                // In RTL: tapping right side goes back, left side advances
                                val width = size.width.toFloat()
                                if (offset.x < width * 0.35f) {
                                    if (currentIndex < stories.lastIndex) currentIndex++ else onDismiss()
                                } else if (offset.x > width * 0.65f) {
                                    if (currentIndex > 0) currentIndex-- else progress = 0f
                                }
                            }
                        )
                    }
            ) {
                if (story.type == StoryType.TEXT) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = story.caption,
                            color = Color.White,
                            fontSize = fontSizeSp,
                            fontWeight = textWeight,
                            fontStyle = textStyle,
                            fontFamily = TajawalFontFamily,
                            textAlign = TextAlign.Center,
                            lineHeight = (fontSizeSp.value + 10).sp
                        )
                    }
                } else if (story.type == StoryType.AUDIO) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            onClick = {
                                val player = audioPlayer
                                if (player != null) {
                                    runCatching {
                                        if (player.isPlaying) {
                                            player.pause()
                                            isAudioPlaying = false
                                        } else {
                                            player.start()
                                            isAudioPlaying = true
                                        }
                                    }
                                }
                            },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.22f),
                            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.5f)),
                            modifier = Modifier.size(116.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isAudioPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isAudioPlaying) "إيقاف مؤقت" else "تشغيل",
                                    tint = Color.White,
                                    modifier = Modifier.size(56.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(14, 24, 34, 20, 30, 18, 28, 14).forEach { h ->
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height((if (isAudioPlaying) h else (h / 2 + 6)).dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.White.copy(alpha = if (isAudioPlaying) 0.92f else 0.5f))
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = story.caption.ifBlank { "حالة صوتية" },
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Normal,
                            fontFamily = TajawalFontFamily,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(story.mediaUrl.ifEmpty { story.avatarUrl })
                            .crossfade(true)
                            .build(),
                        contentDescription = story.userName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Subtle Top & Bottom Scrims
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f))))
                )

                // Top Segmented Progress Bars + Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        stories.forEachIndexed { idx, _ ->
                            val segProgress = when {
                                idx < safeIndex -> 1f
                                idx == safeIndex -> progress
                                else -> 0f
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(2.8.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.35f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(segProgress)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StoryUserAvatar(
                                avatarUrl = story.avatarUrl,
                                userId = story.userId,
                                userName = story.userName,
                                sizeDp = 38
                            )
                            Column {
                                Text(
                                    text = if (isOwnStory) "حالتي" else story.userName.ifBlank { "مستخدم" },
                                    color = Color.White,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    fontFamily = TajawalFontFamily
                                )
                                Text(
                                    text = StoryManager.formatRelativeArabicTime(story.timestamp),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (isOwnStory && onDeleteStory != null) {
                                IconButton(
                                    onClick = { onDeleteStory(story.id) },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "حذف الحالة",
                                        tint = Color(0xFFFF6B6B),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "إغلاق",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Attached Music Floating Badge on Photo/Text Stories
                    if (story.type != StoryType.AUDIO && story.musicUrl.isNotBlank()) {
                        Surface(
                            onClick = {
                                audioPlayer?.let { player ->
                                    runCatching {
                                        if (player.isPlaying) {
                                            player.pause()
                                            isAudioPlaying = false
                                        } else {
                                            player.start()
                                            isAudioPlaying = true
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Black.copy(alpha = 0.42f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isAudioPlaying) Icons.Default.MusicNote else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = story.musicTitle.ifBlank { "موسيقى مرفقة" },
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 200.dp)
                                )
                            }
                        }
                    }
                }

                // Bottom Caption + Viewers / Reply Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (story.type == StoryType.PHOTO && story.caption.isNotBlank()) {
                        Text(
                            text = story.caption,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontFamily = TajawalFontFamily,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }

                    if (isOwnStory) {
                        Surface(
                            onClick = { showViewersSheet = true },
                            shape = RoundedCornerShape(22.dp),
                            color = Color.Black.copy(alpha = 0.42f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = "${story.viewerNames.size} مشاهدة",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontFamily = TajawalFontFamily
                                )
                            }
                        }
                    } else if (onSendReply != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(24.dp))
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                BasicTextField(
                                    value = replyText,
                                    onValueChange = { replyText = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp, fontFamily = TajawalFontFamily),
                                    cursorBrush = SolidColor(Color.White),
                                    decorationBox = { inner ->
                                        if (replyText.isEmpty()) {
                                            Text(
                                                text = "رد على الحالة...",
                                                color = Color.White.copy(alpha = 0.7f),
                                                fontSize = 13.5.sp,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                        inner()
                                    }
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(if (replyText.isNotBlank()) Color(0xFF0878F9) else Color.White.copy(alpha = 0.22f))
                                    .clickable(enabled = replyText.isNotBlank()) {
                                        onSendReply(story, replyText.trim())
                                        replyText = ""
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Send,
                                    contentDescription = "إرسال",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showViewersSheet) {
        val tokens = appTokens()
        AlertDialog(
            onDismissRequest = { showViewersSheet = false },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "المشاهدون (${story.viewerNames.size})",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            },
            text = {
                if (story.viewerNames.isEmpty()) {
                    Text(
                        text = "لم يشاهد أحد هذه الحالة بعد.",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Light,
                        color = tokens.textSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(story.viewerNames) { viewer ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = viewer.take(1).uppercase(),
                                        color = tokens.primary,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                                Text(
                                    text = viewer,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showViewersSheet = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.primary)
                }
            }
        )
    }
}

private data class DevicePhotoItem(
    val id: Long,
    val uri: Uri,
    val bucketName: String,
    val dateModified: Long
)

private data class DevicePhotoAlbum(
    val rawName: String,
    val displayName: String,
    val count: Int
)

private fun friendlyArabicAlbumName(raw: String): String {
    return when (raw.trim().lowercase()) {
        "camera", "dcim" -> "الكاميرا"
        "screenshots" -> "لقطات الشاشة"
        "download", "downloads" -> "التنزيلات"
        "pictures" -> "الصور"
        "whatsapp images" -> "صور واتساب"
        "telegram" -> "تيليجرام"
        "movies" -> "الأفلام"
        "saved pictures" -> "الصور المحفوظة"
        else -> raw.ifBlank { "مجلد" }
    }
}

private fun hasDeviceImagePermission(context: Context): Boolean {
    val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
}

private fun loadDevicePhotosAndAlbums(context: Context): Pair<List<DevicePhotoItem>, List<DevicePhotoAlbum>> {
    val photos = mutableListOf<DevicePhotoItem>()
    val albumCounts = LinkedHashMap<String, Int>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.DATE_ADDED
    )
    val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"
    runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val dateModCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val bucket = if (bucketCol >= 0) cursor.getString(bucketCol).orEmpty().trim() else ""
                val safeBucket = bucket.ifBlank { "Pictures" }
                val dateMod = if (dateModCol >= 0) cursor.getLong(dateModCol) else 0L
                val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                photos.add(DevicePhotoItem(id = id, uri = contentUri, bucketName = safeBucket, dateModified = dateMod))
                albumCounts[safeBucket] = (albumCounts[safeBucket] ?: 0) + 1
            }
        }
    }
    val albums = albumCounts.entries
        .sortedByDescending { it.value }
        .map { (raw, count) ->
            DevicePhotoAlbum(
                rawName = raw,
                displayName = friendlyArabicAlbumName(raw),
                count = count
            )
        }
    return photos to albums
}

private fun resolveDisplayFileName(context: Context, uri: Uri): String {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.substringBeforeLast(".") ?: "" else ""
            } else ""
        } ?: ""
    }.getOrDefault("")
}

@Composable
private fun AddStoryPickerBottomSheet(
    onDismiss: () -> Unit,
    onSelectText: () -> Unit,
    onSelectMusic: () -> Unit,
    onSelectVoice: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenSystemGallery: () -> Unit,
    onSelectPhoto: (Uri) -> Unit
) {
    val context = LocalContext.current
    val tokens = appTokens()
    val requiredPerm = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    var hasPermission by remember { mutableStateOf(hasDeviceImagePermission(context)) }
    var isLoadingPhotos by remember { mutableStateOf(false) }
    var allPhotos by remember { mutableStateOf<List<DevicePhotoItem>>(emptyList()) }
    var albums by remember { mutableStateOf<List<DevicePhotoAlbum>>(emptyList()) }
    var selectedAlbumKey by remember { mutableStateOf("__ALL__") }
    var showAlbumDropdown by remember { mutableStateOf(false) }
    var showAllPhotosMode by remember { mutableStateOf(false) }
    var askedPermissionOnce by remember { mutableStateOf(false) }

    val imagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            isLoadingPhotos = true
            val (loadedPhotos, loadedAlbums) = withContext(Dispatchers.IO) {
                loadDevicePhotosAndAlbums(context)
            }
            allPhotos = loadedPhotos
            albums = loadedAlbums
            isLoadingPhotos = false
        } else if (!askedPermissionOnce) {
            askedPermissionOnce = true
            imagePermissionLauncher.launch(requiredPerm)
        }
    }

    val filteredPhotos = remember(allPhotos, selectedAlbumKey, showAllPhotosMode) {
        val base = if (selectedAlbumKey == "__ALL__") {
            allPhotos
        } else {
            allPhotos.filter { it.bucketName.equals(selectedAlbumKey, ignoreCase = true) }
        }
        if (showAllPhotosMode) base else base.take(90)
    }

    val selectedAlbumTitle = remember(selectedAlbumKey, albums) {
        if (selectedAlbumKey == "__ALL__") {
            "المستخدمة حديثاً"
        } else {
            albums.firstOrNull { it.rawName.equals(selectedAlbumKey, ignoreCase = true) }?.displayName
                ?: friendlyArabicAlbumName(selectedAlbumKey)
        }
    }

    val sheetBackground = if (tokens.isBlueGlass) {
        Brush.verticalGradient(listOf(Color(0xFFF6FAFF), Color(0xFFEAF3FF)))
    } else {
        Brush.verticalGradient(listOf(tokens.dialogContainer, tokens.dialogContainer))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF06152B).copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = Color.Transparent,
                    border = BorderStroke(
                        1.dp,
                        if (tokens.isBlueGlass) Color.White.copy(alpha = 0.9f) else tokens.border
                    ),
                    shadowElevation = 18.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(if (showAllPhotosMode) 0.95f else 0.84f)
                        .align(Alignment.BottomCenter)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(sheetBackground)
                            .navigationBarsPadding()
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Top drag handle pill
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(38.dp)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primary.copy(alpha = 0.25f))
                                )
                            }

                            if (!showAllPhotosMode) {
                                // Header: Close 'X' on right + centered "إضافة حالة"
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    IconButton(
                                        onClick = onDismiss,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .align(Alignment.CenterStart)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "إغلاق",
                                            tint = tokens.textPrimary,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                    Text(
                                        text = "إضافة حالة",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Normal,
                                        fontFamily = TajawalFontFamily,
                                        color = tokens.textPrimary,
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Quick Actions Row: ONLY 3 items (نص، موسيقى، صوتية) — NO مخطط button
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    AddStoryQuickActionCircle(
                                        icon = Icons.Default.Edit,
                                        label = "نص",
                                        onClick = onSelectText
                                    )
                                    AddStoryQuickActionCircle(
                                        icon = Icons.Default.MusicNote,
                                        label = "موسيقى",
                                        onClick = onSelectMusic
                                    )
                                    AddStoryQuickActionCircle(
                                        icon = Icons.Default.Mic,
                                        label = "صوتية",
                                        onClick = onSelectVoice
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                // Album dropdown selector ("المستخدمة حديثاً ▾")
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (hasPermission) {
                                                    showAlbumDropdown = true
                                                } else {
                                                    onOpenSystemGallery()
                                                }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = selectedAlbumTitle,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Normal,
                                            fontFamily = TajawalFontFamily,
                                            color = tokens.textSecondary
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = tokens.textSecondary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }

                                    DropdownMenu(
                                        expanded = showAlbumDropdown,
                                        onDismissRequest = { showAlbumDropdown = false },
                                        modifier = Modifier.background(
                                            if (tokens.isBlueGlass) Color(0xFFF7FBFF) else tokens.dialogContainer
                                        )
                                    ) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "المستخدمة حديثاً (${allPhotos.size})",
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (selectedAlbumKey == "__ALL__") tokens.primary else tokens.textPrimary
                                                )
                                            },
                                            onClick = {
                                                selectedAlbumKey = "__ALL__"
                                                showAlbumDropdown = false
                                            }
                                        )
                                        albums.forEach { album ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = "${album.displayName} (${album.count})",
                                                        fontFamily = TajawalFontFamily,
                                                        color = if (selectedAlbumKey == album.rawName) tokens.primary else tokens.textPrimary
                                                    )
                                                },
                                                onClick = {
                                                    selectedAlbumKey = album.rawName
                                                    showAlbumDropdown = false
                                                }
                                            )
                                        }
                                    }
                                }
                            } else {
                                // Expanded All-Photos Header (after tapping the bottom Folder button)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    IconButton(
                                        onClick = { showAllPhotosMode = false },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ArrowForward,
                                            contentDescription = "رجوع",
                                            tint = tokens.textPrimary
                                        )
                                    }
                                    Text(
                                        text = if (selectedAlbumKey == "__ALL__") {
                                            "كل الصور (${allPhotos.size})"
                                        } else {
                                            "$selectedAlbumTitle (${filteredPhotos.size})"
                                        },
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Normal,
                                        fontFamily = TajawalFontFamily,
                                        color = tokens.textPrimary
                                    )
                                    IconButton(
                                        onClick = onOpenSystemGallery,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PhotoLibrary,
                                            contentDescription = "المعرض",
                                            tint = tokens.primary
                                        )
                                    }
                                }

                                // Album Filter Chips
                                if (albums.isNotEmpty()) {
                                    LazyRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        item {
                                            val isSelected = selectedAlbumKey == "__ALL__"
                                            Surface(
                                                onClick = { selectedAlbumKey = "__ALL__" },
                                                shape = RoundedCornerShape(20.dp),
                                                color = if (isSelected) tokens.primary else Color.White.copy(alpha = 0.8f),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isSelected) tokens.primary else tokens.border
                                                )
                                            ) {
                                                Text(
                                                    text = "الكل (${allPhotos.size})",
                                                    fontSize = 12.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isSelected) Color.White else tokens.textPrimary,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                                )
                                            }
                                        }
                                        items(albums, key = { it.rawName }) { album ->
                                            val isSelected = selectedAlbumKey == album.rawName
                                            Surface(
                                                onClick = { selectedAlbumKey = album.rawName },
                                                shape = RoundedCornerShape(20.dp),
                                                color = if (isSelected) tokens.primary else Color.White.copy(alpha = 0.8f),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isSelected) tokens.primary else tokens.border
                                                )
                                            ) {
                                                Text(
                                                    text = "${album.displayName} (${album.count})",
                                                    fontSize = 12.5.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (isSelected) Color.White else tokens.textPrimary,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 3-Column Photo Grid (Camera tile first + recent device photos)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(3),
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    contentPadding = PaddingValues(bottom = 86.dp)
                                ) {
                                    // First tile in normal mode (top-right in RTL): Camera tile
                                    if (!showAllPhotosMode) {
                                        item(key = "camera_tile") {
                                            Box(
                                                modifier = Modifier
                                                    .aspectRatio(1f)
                                                    .background(
                                                        if (tokens.isBlueGlass) Color.White.copy(alpha = 0.92f) else tokens.surface
                                                    )
                                                    .border(0.6.dp, tokens.border.copy(alpha = 0.65f))
                                                    .clickable(onClick = onOpenCamera),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.PhotoCamera,
                                                        contentDescription = "الكاميرا",
                                                        tint = tokens.primary,
                                                        modifier = Modifier.size(30.dp)
                                                    )
                                                    Text(
                                                        text = "الكاميرا",
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Normal,
                                                        fontFamily = TajawalFontFamily,
                                                        color = tokens.textSecondary
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (hasPermission && filteredPhotos.isNotEmpty()) {
                                        gridItems(filteredPhotos, key = { it.id }) { photo ->
                                            SubcomposeAsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(photo.uri)
                                                    .size(320)
                                                    .crossfade(true)
                                                    .diskCachePolicy(CachePolicy.ENABLED)
                                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                                    .build(),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .aspectRatio(1f)
                                                    .background(tokens.primarySoft)
                                                    .clickable { onSelectPhoto(photo.uri) }
                                            )
                                        }
                                    }
                                }

                                // Loading / Permission / Empty overlay
                                if (isLoadingPhotos) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(top = 40.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = tokens.primary,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                } else if (!hasPermission) {
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(horizontal = 28.dp, vertical = 16.dp)
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(Color.White.copy(alpha = 0.88f))
                                            .border(1.dp, tokens.border, RoundedCornerShape(22.dp))
                                            .padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PhotoLibrary,
                                            contentDescription = null,
                                            tint = tokens.primary,
                                            modifier = Modifier.size(34.dp)
                                        )
                                        Text(
                                            text = "اسمح بالوصول لعرض صورك الحديثة هنا مباشرة",
                                            fontSize = 14.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = tokens.textPrimary,
                                            textAlign = TextAlign.Center
                                        )
                                        BlueGlassPrimaryButton(
                                            text = "عرض صور الهاتف",
                                            icon = Icons.Default.PhotoLibrary,
                                            onClick = { imagePermissionLauncher.launch(requiredPerm) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        TextButton(onClick = onOpenSystemGallery) {
                                            Text(
                                                text = "أو اختر من المعرض مباشرة",
                                                fontFamily = TajawalFontFamily,
                                                color = tokens.primary,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                } else if (filteredPhotos.isEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ImageNotSupported,
                                            contentDescription = null,
                                            tint = tokens.textSecondary.copy(alpha = 0.6f),
                                            modifier = Modifier.size(32.dp)
                                        )
                                        Text(
                                            text = "لا توجد صور في هذا المجلد",
                                            fontSize = 14.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        // Floating bottom-left Folder Button (matches reference placement & shows all photos)
                        Surface(
                            onClick = {
                                if (showAllPhotosMode) {
                                    onOpenSystemGallery()
                                } else if (hasPermission && allPhotos.isNotEmpty()) {
                                    showAllPhotosMode = true
                                } else {
                                    onOpenSystemGallery()
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = if (tokens.isBlueGlass) Color.White.copy(alpha = 0.94f) else tokens.surface,
                            border = BorderStroke(1.dp, tokens.borderStrong),
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 18.dp)
                                .size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (showAllPhotosMode) Icons.Default.PhotoLibrary else Icons.Default.FolderOpen,
                                    contentDescription = if (showAllPhotosMode) "فتح المعرض" else "كل الصور والمجلدات",
                                    tint = tokens.primaryDark,
                                    modifier = Modifier.size(25.dp)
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
private fun AddStoryQuickActionCircle(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = if (tokens.isBlueGlass) Color.White.copy(alpha = 0.9f) else tokens.surface,
            border = BorderStroke(1.dp, tokens.border),
            shadowElevation = if (tokens.isBlueGlass) 3.dp else 0.dp,
            modifier = Modifier.size(58.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tokens.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Normal,
            fontFamily = TajawalFontFamily,
            color = tokens.textPrimary
        )
    }
}

@Composable
private fun AudioStoryPublishDialog(
    audioUri: Uri,
    initialTitle: String,
    friends: List<FriendItem>,
    initialAudience: StoryAudienceSelection,
    isUploading: Boolean,
    onDismiss: () -> Unit,
    onPublish: (String, Int, StoryAudienceSelection) -> Unit
) {
    val context = LocalContext.current
    var bgIndex by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(initialTitle) }
    var isPlaying by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var audience by remember { mutableStateOf(initialAudience) }
    var showPrivacyPicker by remember { mutableStateOf(false) }

    DisposableEffect(audioUri) {
        var mp: MediaPlayer? = null
        runCatching {
            mp = MediaPlayer().apply {
                setDataSource(context, audioUri)
                setOnPreparedListener { p ->
                    player = p
                }
                setOnCompletionListener {
                    isPlaying = false
                }
                prepareAsync()
            }
        }
        onDispose {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            player = null
            isPlaying = false
        }
    }

    val gradient = StoryManager.textGradients[bgIndex % StoryManager.textGradients.size]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(gradient))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    IconButton(
                        onClick = { bgIndex = (bgIndex + 1) % StoryManager.textGradients.size },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                    ) {
                        Icon(Icons.Default.Palette, contentDescription = "تغيير اللون", tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Surface(
                        onClick = {
                            player?.let { mp ->
                                runCatching {
                                    if (mp.isPlaying) {
                                        mp.pause()
                                        isPlaying = false
                                    } else {
                                        mp.start()
                                        isPlaying = true
                                    }
                                }
                            }
                        },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.22f),
                        border = BorderStroke(2.dp, Color.White.copy(alpha = 0.5f)),
                        modifier = Modifier.size(104.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "إيقاف" else "معاينة",
                                tint = Color.White,
                                modifier = Modifier.size(50.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.24f))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        BasicTextField(
                            value = title,
                            onValueChange = { title = it },
                            textStyle = TextStyle(
                                color = Color.White,
                                fontSize = 18.sp,
                                fontFamily = TajawalFontFamily,
                                textAlign = TextAlign.Center
                            ),
                            cursorBrush = SolidColor(Color.White),
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (title.isEmpty()) {
                                    Text(
                                        text = "عنوان المقطع الصوتي...",
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 16.sp,
                                        fontFamily = TajawalFontFamily,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                inner()
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showPrivacyPicker = true },
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Black.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text(
                                text = formatAudienceChipLabel(audience),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(enabled = !isUploading) {
                                onPublish(title.trim().ifBlank { "حالة موسيقية" }, bgIndex, audience)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isUploading) {
                            CircularProgressIndicator(
                                color = Color(0xFF0A6BFF),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Send,
                                contentDescription = "نشر",
                                tint = Color(0xFF0A6BFF),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPrivacyPicker) {
        StoryPrivacyDialog(
            friends = friends,
            initialAudience = audience,
            onDismiss = { showPrivacyPicker = false },
            onConfirmAudience = { chosen ->
                audience = chosen
                showPrivacyPicker = false
            }
        )
    }
}

@Composable
private fun VoiceStoryRecorderDialog(
    friends: List<FriendItem>,
    initialAudience: StoryAudienceSelection,
    isUploading: Boolean,
    onDismiss: () -> Unit,
    onPublish: (Uri, String, Int, StoryAudienceSelection) -> Unit
) {
    val context = LocalContext.current
    var bgIndex by remember { mutableIntStateOf(0) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var caption by remember { mutableStateOf("") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var audience by remember { mutableStateOf(initialAudience) }
    var showPrivacyPicker by remember { mutableStateOf(false) }

    fun stopRecordingSafely() {
        val r = recorder
        recorder = null
        isRecording = false
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
    }

    fun startRecording() {
        runCatching { previewPlayer?.stop() }
        runCatching { previewPlayer?.release() }
        previewPlayer = null
        isPlaying = false

        val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
        val file = File(dir, "voice_story_${System.currentTimeMillis()}.m4a")
        val ok = runCatching {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(44100)
            mr.setAudioEncodingBitRate(96000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            recordedFile = file
            elapsedSec = 0
            isRecording = true
        }.isSuccess
        if (!ok) {
            Toast.makeText(context, "تعذر بدء التسجيل الصوتي", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(isRecording) {
        while (isRecording) {
            delay(1000L)
            elapsedSec++
            if (elapsedSec >= 30) {
                stopRecordingSafely()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopRecordingSafely()
            runCatching { previewPlayer?.stop() }
            runCatching { previewPlayer?.release() }
            previewPlayer = null
        }
    }

    val gradient = StoryManager.textGradients[bgIndex % StoryManager.textGradients.size]
    val formattedTime = String.format(java.util.Locale.ENGLISH, "0:%02d", elapsedSec)

    Dialog(
        onDismissRequest = {
            stopRecordingSafely()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(gradient))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            stopRecordingSafely()
                            onDismiss()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    IconButton(
                        onClick = { bgIndex = (bgIndex + 1) % StoryManager.textGradients.size },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                    ) {
                        Icon(Icons.Default.Palette, contentDescription = "تغيير اللون", tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Text(
                        text = if (isRecording) "جاري التسجيل... $formattedTime"
                        else if (recordedFile != null && (recordedFile?.length() ?: 0L) > 0L) "تم التسجيل ($formattedTime)"
                        else "اضغط للتسجيل (حتى 30 ثانية)",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontFamily = TajawalFontFamily
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = {
                                if (isRecording) {
                                    stopRecordingSafely()
                                } else {
                                    startRecording()
                                }
                            },
                            shape = CircleShape,
                            color = if (isRecording) Color(0xFFFF4D4D) else Color.White.copy(alpha = 0.24f),
                            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.65f)),
                            modifier = Modifier.size(92.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                                    contentDescription = if (isRecording) "إيقاف" else "تسجيل",
                                    tint = Color.White,
                                    modifier = Modifier.size(42.dp)
                                )
                            }
                        }

                        if (!isRecording && recordedFile != null && (recordedFile?.length() ?: 0L) > 0L) {
                            Surface(
                                onClick = {
                                    val file = recordedFile ?: return@Surface
                                    if (isPlaying) {
                                        runCatching { previewPlayer?.pause() }
                                        isPlaying = false
                                    } else {
                                        runCatching { previewPlayer?.release() }
                                        runCatching {
                                            previewPlayer = MediaPlayer().apply {
                                                setDataSource(file.absolutePath)
                                                setOnCompletionListener { isPlaying = false }
                                                prepare()
                                                start()
                                            }
                                            isPlaying = true
                                        }
                                    }
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.24f),
                                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.55f)),
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "معاينة",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!isRecording && recordedFile != null && (recordedFile?.length() ?: 0L) > 0L) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.Black.copy(alpha = 0.22f))
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            BasicTextField(
                                value = caption,
                                onValueChange = { caption = it },
                                textStyle = TextStyle(
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontFamily = TajawalFontFamily,
                                    textAlign = TextAlign.Center
                                ),
                                cursorBrush = SolidColor(Color.White),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (caption.isEmpty()) {
                                        Text(
                                            text = "أضف عنواناً اختيارياً...",
                                            color = Color.White.copy(alpha = 0.65f),
                                            fontSize = 14.sp,
                                            fontFamily = TajawalFontFamily,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    inner()
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { showPrivacyPicker = true },
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Black.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text(
                                text = formatAudienceChipLabel(audience),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily
                            )
                        }
                    }
                    val canPublish = !isRecording && recordedFile != null && (recordedFile?.length() ?: 0L) > 0L && !isUploading
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(if (canPublish) Color.White else Color.White.copy(alpha = 0.35f))
                            .clickable(enabled = canPublish) {
                                recordedFile?.let { file ->
                                    onPublish(
                                        Uri.fromFile(file),
                                        caption.trim().ifBlank { "رسالة صوتية" },
                                        bgIndex,
                                        audience
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isUploading) {
                            CircularProgressIndicator(
                                color = Color(0xFF0A6BFF),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Send,
                                contentDescription = "نشر",
                                tint = Color(0xFF0A6BFF),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPrivacyPicker) {
        StoryPrivacyDialog(
            friends = friends,
            initialAudience = audience,
            onDismiss = { showPrivacyPicker = false },
            onConfirmAudience = { chosen ->
                audience = chosen
                showPrivacyPicker = false
            }
        )
    }
}

