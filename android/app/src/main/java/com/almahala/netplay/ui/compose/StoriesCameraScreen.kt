package com.almahala.netplay.ui.compose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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

    fun isMine(group: StoryUserGroup): Boolean {
        return (myUserId.isNotBlank() && group.userId.equals(myUserId, ignoreCase = true)) ||
            (myUserName.isNotBlank() && group.userName.equals(myUserName, ignoreCase = true))
    }

    val myGroup = allGroups.firstOrNull { isMine(it) }
    val otherGroups = allGroups.filterNot { isMine(it) }
    val recentUpdates = otherGroups.filter { it.hasUnviewed }
    val viewedUpdates = otherGroups.filterNot { it.hasUnviewed }
    val currentPrivacy = remember(rev) { StoryManager.getPrivacyMode(context) }

    fun publishPhotoStory(uri: Uri, caption: String) {
        if (isUploadingStory) return
        isUploadingStory = true
        scope.launch(Dispatchers.IO) {
            var localSavedUri = uri.toString()
            var compressedBytes: ByteArray? = null
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                if (bmp != null) {
                    val dir = File(context.filesDir, "stories_media").apply { mkdirs() }
                    val localFile = File(dir, "story_${System.currentTimeMillis()}.jpg")
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                    bmp.recycle()
                    compressedBytes = baos.toByteArray()
                    FileOutputStream(localFile).use { it.write(compressedBytes) }
                    localSavedUri = Uri.fromFile(localFile).toString()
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

            withContext(Dispatchers.Main) {
                StoryManager.saveStory(
                    context = context,
                    userId = myUserId,
                    userName = myUserName,
                    avatarUrl = myAvatarUrl,
                    mediaUrl = finalMediaUrl,
                    caption = caption.trim(),
                    type = StoryType.PHOTO,
                    privacyMode = StoryManager.getPrivacyMode(context)
                )
                isUploadingStory = false
                pendingPhotoUri = null
                pendingPhotoCaption = ""
                Toast.makeText(context, "تم نشر حالتك بنجاح", Toast.LENGTH_SHORT).show()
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

    // Add Story Chooser Dialog
    if (showAddChooserSheet) {
        AlertDialog(
            onDismissRequest = { showAddChooserSheet = false },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "إضافة حالة جديدة",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BlueGlassPrimaryButton(
                        text = "اختيار صورة من المعرض",
                        icon = Icons.Default.PhotoLibrary,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            showAddChooserSheet = false
                            galleryPicker.launch("image/*")
                        }
                    )
                    BlueGlassSecondaryButton(
                        text = "التقاط صورة بالكاميرا",
                        icon = Icons.Default.CameraAlt,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            showAddChooserSheet = false
                            cameraLauncher.launch(null)
                        }
                    )
                    BlueGlassSecondaryButton(
                        text = "كتابة حالة نصية ملونة",
                        icon = Icons.Default.TextFields,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            showAddChooserSheet = false
                            showTextComposer = true
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddChooserSheet = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            }
        )
    }

    // Photo Story Preview & Publish Dialog
    if (pendingPhotoUri != null) {
        Dialog(
            onDismissRequest = { if (!isUploadingStory) pendingPhotoUri = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF060B14))
            ) {
                SubcomposeAsyncImage(
                    model = pendingPhotoUri,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { if (!isUploadingStory) pendingPhotoUri = null },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Black.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = currentPrivacy.label,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontFamily = TajawalFontFamily,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(26.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(26.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        BasicTextField(
                            value = pendingPhotoCaption,
                            onValueChange = { pendingPhotoCaption = it },
                            textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontFamily = TajawalFontFamily),
                            cursorBrush = SolidColor(Color.White),
                            maxLines = 3,
                            decorationBox = { inner ->
                                if (pendingPhotoCaption.isEmpty()) {
                                    Text(
                                        text = "أضف تعليقاً لحالتك...",
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 14.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                                inner()
                            }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark)))
                            .clickable(enabled = !isUploadingStory) {
                                pendingPhotoUri?.let { publishPhotoStory(it, pendingPhotoCaption) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isUploadingStory) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(Icons.Default.Send, contentDescription = "نشر", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }

    // Text Status Composer Dialog (WhatsApp style with gradients & fonts)
    if (showTextComposer) {
        TextStoryComposerDialog(
            privacyLabel = currentPrivacy.label,
            onDismiss = { showTextComposer = false },
            onPublish = { text, bgIndex, fontIndex ->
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
                    privacyMode = StoryManager.getPrivacyMode(context)
                )
                showTextComposer = false
                Toast.makeText(context, "تم نشر حالتك النصية", Toast.LENGTH_SHORT).show()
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
                        text = "رد على حالتك: $replyText",
                        type = "text"
                    ) { ok, _ ->
                        Toast.makeText(
                            context,
                            if (ok) "تم إرسال ردك إلى ${story.userName}" else "تعذر إرسال الرد حالياً",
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
    privacyLabel: String,
    onDismiss: () -> Unit,
    onPublish: (text: String, bgIndex: Int, fontIndex: Int) -> Unit
) {
    var statusText by remember { mutableStateOf("") }
    var bgIndex by remember { mutableIntStateOf(0) }
    var fontIndex by remember { mutableIntStateOf(0) }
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
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(currentGradient))
            ) {
                // Top controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.25f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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

                // Bottom Palette Strip & Publish Button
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
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Black.copy(alpha = 0.25f)
                        ) {
                            Text(
                                text = privacyLabel,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontFamily = TajawalFontFamily,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .shadow(8.dp, CircleShape)
                                .clip(CircleShape)
                                .background(if (statusText.isNotBlank()) Color.White else Color.White.copy(alpha = 0.4f))
                                .clickable(enabled = statusText.isNotBlank()) {
                                    onPublish(statusText, bgIndex, fontIndex)
                                },
                            contentAlignment = Alignment.Center
                        ) {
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

@Composable
private fun StoryPrivacyDialog(
    friends: List<FriendItem>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = appTokens()
    var mode by remember { mutableStateOf(StoryManager.getPrivacyMode(context)) }
    var excluded by remember { mutableStateOf(StoryManager.getPrivacyExcludedIds(context)) }
    var onlyIds by remember { mutableStateOf(StoryManager.getPrivacyOnlyIds(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.dialogContainer,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "خصوصية الحالة",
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

                if ((mode == StoryPrivacyMode.EXCEPT || mode == StoryPrivacyMode.ONLY) && friends.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (mode == StoryPrivacyMode.EXCEPT) "اختر المستثنين:" else "اختر المسموح لهم:",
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
        },
        confirmButton = {
            BlueGlassPrimaryButton(
                text = "حفظ",
                height = 40.dp,
                onClick = {
                    StoryManager.setPrivacyMode(context, mode)
                    StoryManager.setPrivacyExcludedIds(context, excluded)
                    StoryManager.setPrivacyOnlyIds(context, onlyIds)
                    Toast.makeText(context, "تم تحديث خصوصية الحالة", Toast.LENGTH_SHORT).show()
                    onDismiss()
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

    LaunchedEffect(story.id) {
        progress = 0f
        if (!isOwnStory) {
            StoryManager.markStoryViewed(context, story.id, viewerName)
        }
        val stepMs = 50L
        val totalMs = 5000L
        while (progress < 1f) {
            delay(stepMs)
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
                    .background(if (story.type == StoryType.TEXT) Brush.linearGradient(bgGradient) else Brush.verticalGradient(listOf(Color(0xFF070C16), Color(0xFF0F172A))))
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
