package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.compose.ui.layout.ContentScale
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.SettingsActivity
import com.almahala.netplay.UserManager
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

data class ChatConversation(
    val id: String,
    val name: String,
    val lastMsg: String,
    val time: String,
    val avatar: String,
    val isOnline: Boolean = false,
    val unreadCount: Int = 0,
    val isRead: Boolean = true,
    val category: String = "All"
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var selectedTab by remember { mutableStateOf(0) } // 0: الكل, 1: المجموعات, 2: القنوات
    val tabs = listOf("الكل", "المجموعات", "القنوات")
    var searchQuery by remember { mutableStateOf("") }
    val initialConversations = remember {
        CloudflareClient.getLocalConversations(context).map { c ->
            val timeStr = if (c.lastMessageAt > 0) {
                try {
                    val diff = System.currentTimeMillis() - c.lastMessageAt
                    if (diff < 60_000) "الآن"
                    else if (diff < 3600_000) "${diff / 60_000} د"
                    else java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(c.lastMessageAt))
                } catch (_: Exception) { "الآن" }
            } else "الآن"
            val resolvedAvatar = CloudflareClient.normalizeAvatarUrl(context, c.otherAvatar)
                .ifBlank { CloudflareClient.getCachedUserAvatar(context, c.otherUserId, c.otherUsername) }
            val resolvedName = CloudflareClient.pickBestHumanName(
                c.otherUsername,
                CloudflareClient.getCachedUserDisplayName(context, c.otherUserId, c.otherUsername)
            )
            ChatConversation(
                id = c.otherUserId,
                name = resolvedName,
                lastMsg = c.lastMessageText.ifBlank { "محادثة جديدة" },
                time = timeStr,
                avatar = resolvedAvatar,
                isOnline = c.isOnline,
                unreadCount = c.unreadCount,
                isRead = c.unreadCount == 0,
                category = "All"
            )
        }
    }
    var conversations by remember { mutableStateOf<List<ChatConversation>>(initialConversations) }
    var friendAvatarMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val attemptedAvatarLookups = remember { mutableStateMapOf<String, Long>() }
    var showAdminDialog by remember { mutableStateOf(false) }

    val chatPrefs = remember { context.getSharedPreferences("chat_list_prefs", Context.MODE_PRIVATE) }
    var pinnedIds by remember { mutableStateOf(chatPrefs.getStringSet("pinned_chat_ids", emptySet())?.toSet() ?: emptySet()) }
    var archivedIds by remember { mutableStateOf(chatPrefs.getStringSet("archived_chat_ids", emptySet())?.toSet() ?: emptySet()) }
    var mutedIds by remember { mutableStateOf(chatPrefs.getStringSet("muted_chat_ids", emptySet())?.toSet() ?: emptySet()) }
    var restrictedIds by remember { mutableStateOf(chatPrefs.getStringSet("restricted_chat_ids", emptySet())?.toSet() ?: emptySet()) }
    var blockedIds by remember { mutableStateOf(chatPrefs.getStringSet("blocked_chat_ids", emptySet())?.toSet() ?: emptySet()) }
    var manualUnreadIds by remember { mutableStateOf(chatPrefs.getStringSet("manual_unread_ids", emptySet())?.toSet() ?: emptySet()) }
    var showArchivedOnly by remember { mutableStateOf(false) }
    var localGroupNames by remember {
        mutableStateOf(
            chatPrefs.getString("local_group_chats", "")
                ?.split("|")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        )
    }

    var selectedAvatarSheetConv by remember { mutableStateOf<ChatConversation?>(null) }
    var photoPreviewConv by remember { mutableStateOf<ChatConversation?>(null) }
    var groupTargetConv by remember { mutableStateOf<ChatConversation?>(null) }
    var groupNameInput by remember { mutableStateOf("") }
    var blockTargetConv by remember { mutableStateOf<ChatConversation?>(null) }
    var deleteTargetConv by remember { mutableStateOf<ChatConversation?>(null) }

    var currentUser by remember { mutableStateOf(UserManager.getCurrentUser(context)) }
    val isAdmin = remember(currentUser) {
        val u = currentUser
        u != null && (u.isAdmin || u.role == "مشرف" || u.role == "مدير" || u.username.equals("ahmed", ignoreCase = true))
    }

    // Proactively resolve any missing contact avatars or cryptic names from /users/status so names/avatars show immediately
    LaunchedEffect(conversations) {
        val nowMs = System.currentTimeMillis()
        conversations.forEach { conv ->
            val lookupKey = conv.id.ifBlank { conv.name }.trim().lowercase()
            val lastAttempt = attemptedAvatarLookups[lookupKey] ?: 0L
            val needsAvatar = conv.avatar.isBlank()
            val needsName = conv.name.isBlank() || conv.name == "مستخدم" || CloudflareClient.isCrypticIdentifier(conv.name)
            if ((needsAvatar || needsName) && lookupKey.isNotBlank() && (nowMs - lastAttempt > 6000L)) {
                attemptedAvatarLookups[lookupKey] = nowMs
                CloudflareClient.resolveTargetUserIdentity(context, conv.id, conv.name) { _, rName, fetchedAvatar, online ->
                    if (fetchedAvatar.isNotBlank()) {
                        friendAvatarMap = friendAvatarMap + buildMap {
                            if (conv.id.isNotBlank()) put(conv.id.trim().lowercase(), fetchedAvatar)
                            if (conv.name.isNotBlank()) put(conv.name.trim().lowercase(), fetchedAvatar)
                            if (rName.isNotBlank()) put(rName.trim().lowercase(), fetchedAvatar)
                        }
                    }
                    val betterName = CloudflareClient.pickBestHumanName(rName, conv.name)
                    val shouldUpdateName = betterName.isNotBlank() && betterName != "مستخدم" && betterName != conv.name && !CloudflareClient.isCrypticIdentifier(betterName)
                    if ((fetchedAvatar.isNotBlank() && fetchedAvatar != conv.avatar) || shouldUpdateName || online != conv.isOnline) {
                        conversations = conversations.map { item ->
                            if (item.id.equals(conv.id, ignoreCase = true) || item.name.equals(conv.name, ignoreCase = true)) {
                                item.copy(
                                    name = if (shouldUpdateName) betterName else item.name,
                                    avatar = fetchedAvatar.ifBlank { item.avatar },
                                    isOnline = online
                                )
                            } else item
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        CloudflareClient.getFriendsList(context) { friends ->
            if (friends.isNotEmpty()) {
                val map = mutableMapOf<String, String>()
                val nameMap = mutableMapOf<String, String>()
                val onlineMap = mutableMapOf<String, Boolean>()
                friends.forEach { f ->
                    val norm = CloudflareClient.normalizeAvatarUrl(context, f.avatarUrl)
                    val humanName = CloudflareClient.pickBestHumanName(f.name, f.username)
                    if (f.id.isNotBlank()) {
                        onlineMap[f.id.trim().lowercase()] = f.isOnline
                        if (humanName != "مستخدم") nameMap[f.id.trim().lowercase()] = humanName
                    }
                    if (f.username.isNotBlank()) {
                        onlineMap[f.username.trim().lowercase()] = f.isOnline
                        if (humanName != "مستخدم") nameMap[f.username.trim().lowercase()] = humanName
                    }
                    if (norm.isNotBlank()) {
                        if (f.id.isNotBlank()) map[f.id.trim().lowercase()] = norm
                        if (f.username.isNotBlank()) map[f.username.trim().lowercase()] = norm
                    }
                }
                if (map.isNotEmpty()) {
                    friendAvatarMap = friendAvatarMap + map
                }
                conversations = conversations.map { conv ->
                    val kId = conv.id.trim().lowercase()
                    val kName = conv.name.trim().lowercase()
                    val fromFriendAvatar = map[kId] ?: map[kName] ?: ""
                    val fromFriendName = nameMap[kId] ?: nameMap[kName] ?: ""
                    val fromFriendOnline = onlineMap[kId] ?: onlineMap[kName] ?: conv.isOnline
                    val betterName = if ((conv.name.isBlank() || conv.name == "مستخدم" || CloudflareClient.isCrypticIdentifier(conv.name)) && fromFriendName.isNotBlank()) {
                        fromFriendName
                    } else conv.name
                    conv.copy(
                        name = betterName,
                        avatar = conv.avatar.ifBlank { fromFriendAvatar },
                        isOnline = fromFriendOnline
                    )
                }
            }
        }

        var inFlight = false
        var lastAttemptMs = 0L
        while (isActive) {
            currentUser = UserManager.getCurrentUser(context)
            val nowMs = System.currentTimeMillis()
            if (!inFlight || (nowMs - lastAttemptMs > 8000L)) {
                inFlight = true
                lastAttemptMs = nowMs
                CloudflareClient.fetchConversations(context) { list ->
                    inFlight = false
                    val mapped = list.map { c ->
                        val timeStr = if (c.lastMessageAt > 0) {
                            try {
                                val diff = System.currentTimeMillis() - c.lastMessageAt
                                if (diff < 60_000) "الآن"
                                else if (diff < 3600_000) "${diff / 60_000} د"
                                else java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(c.lastMessageAt))
                            } catch (_: Exception) { "الآن" }
                        } else "الآن"
                        val resolvedAvatar = CloudflareClient.normalizeAvatarUrl(context, c.otherAvatar)
                            .ifBlank { friendAvatarMap[c.otherUserId.trim().lowercase()].orEmpty() }
                            .ifBlank { friendAvatarMap[c.otherUsername.trim().lowercase()].orEmpty() }
                            .ifBlank { CloudflareClient.getCachedUserAvatar(context, c.otherUserId, c.otherUsername) }
                        val resolvedName = CloudflareClient.pickBestHumanName(
                            c.otherUsername,
                            CloudflareClient.getCachedUserDisplayName(context, c.otherUserId, c.otherUsername)
                        )
                        ChatConversation(
                            id = c.otherUserId,
                            name = resolvedName,
                            lastMsg = c.lastMessageText.ifBlank { "محادثة جديدة" },
                            time = timeStr,
                            avatar = resolvedAvatar,
                            isOnline = c.isOnline,
                            unreadCount = c.unreadCount,
                            isRead = c.unreadCount == 0,
                            category = "All"
                        )
                    }
                    conversations = mapped
                }
            }
            delay(2500)
        }
    }

    val visibleBase = when {
        selectedTab == 1 -> localGroupNames.mapIndexed { idx, gName ->
            ChatConversation(
                id = "group_${idx}_${gName.hashCode()}",
                name = gName,
                lastMsg = "مجموعة دردشة نشطة",
                time = "الآن",
                avatar = "",
                isOnline = true,
                category = "Groups"
            )
        }
        selectedTab == 2 -> emptyList()
        showArchivedOnly -> conversations.filter { archivedIds.contains(it.id) && !blockedIds.contains(it.id) }
        else -> conversations.filter { !archivedIds.contains(it.id) && !blockedIds.contains(it.id) }
    }

    val filteredConversations = visibleBase
        .filter {
            searchQuery.isEmpty() || it.name.contains(searchQuery, ignoreCase = true) || it.lastMsg.contains(searchQuery, ignoreCase = true)
        }
        .sortedByDescending { pinnedIds.contains(it.id) }

    val archivedCount = remember(conversations, archivedIds, blockedIds) {
        conversations.count { archivedIds.contains(it.id) && !blockedIds.contains(it.id) }
    }

    if (showAdminDialog) {
        AlertDialog(
            onDismissRequest = { showAdminDialog = false },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = { showAdminDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                ) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            title = {
                Text("لوحة التحكم", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
            },
            text = {
                Column {
                    Text("لوحة إدارة النظام والحسابات نشطة ومهيأة بأعلى معايير الأداء والسرعة.", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            },
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(20.dp)
        )
    }

    // 1. Avatar Preview Dialog ("فتح صورة الدردشة")
    photoPreviewConv?.let { pConv ->
        val pRawAvatar = pConv.avatar.ifBlank {
            friendAvatarMap[pConv.id.trim().lowercase()]
                ?: friendAvatarMap[pConv.name.trim().lowercase()]
                ?: CloudflareClient.getCachedUserAvatar(context, pConv.id, pConv.name)
        }
        val pAvatarModel = CloudflareClient.resolveAvatarModel(context, pRawAvatar, pConv.id, pConv.name)
        val pInitial = pConv.name.take(1).uppercase().ifEmpty { "ص" }
        val encodedPName = try { java.net.URLEncoder.encode(pConv.name, "UTF-8") } catch (_: Exception) { pConv.name }
        AlertDialog(
            onDismissRequest = { photoPreviewConv = null },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = pConv.name,
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Color(0xFF0F172A),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(180.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEEF4FB)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (pAvatarModel.toString().isNotBlank()) {
                            SubcomposeAsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(pAvatarModel)
                                    .crossfade(true)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .build(),
                                contentDescription = pConv.name,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop,
                                error = {
                                    Text(
                                        text = pInitial,
                                        fontSize = 52.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF2563EB),
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            )
                        } else {
                            Text(
                                text = pInitial,
                                fontSize = 52.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF2563EB),
                                fontFamily = TajawalFontFamily
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        photoPreviewConv = null
                        navController.navigate("user_profile/${pConv.id}/$encodedPName")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF006AFF)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("الملف الشخصي", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { photoPreviewConv = null }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            }
        )
    }

    // 2. Group Creation Dialog ("إنشاء دردشة جماعية مع ...")
    groupTargetConv?.let { gConv ->
        AlertDialog(
            onDismissRequest = { groupTargetConv = null },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "إنشاء دردشة جماعية مع ${gConv.name}",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = Color(0xFF0F172A)
                )
            },
            text = {
                OutlinedTextField(
                    value = groupNameInput,
                    onValueChange = { groupNameInput = it },
                    label = { Text("اسم المجموعة", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = groupNameInput.trim().ifBlank { "مجموعة ${gConv.name}" }
                        val updated = (listOf(trimmed) + localGroupNames).distinct()
                        localGroupNames = updated
                        chatPrefs.edit().putString("local_group_chats", updated.joinToString("|")).apply()
                        groupTargetConv = null
                        selectedTab = 1
                        Toast.makeText(context, "تم إنشاء المجموعة \"$trimmed\"", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF006AFF)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("إنشاء", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { groupTargetConv = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            }
        )
    }

    // 3. Block Confirmation Dialog ("حظر")
    blockTargetConv?.let { bConv ->
        AlertDialog(
            onDismissRequest = { blockTargetConv = null },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text("حظر ${bConv.name}", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
            },
            text = {
                Text("هل أنت متأكد من حظر ${bConv.name}؟ لن يتمكن من إرسال رسائل أو الاتصال بك.", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updatedBlocked = blockedIds + bConv.id
                        blockedIds = updatedBlocked
                        chatPrefs.edit().putStringSet("blocked_chat_ids", updatedBlocked).apply()
                        CloudflareClient.blockFriend(context, bConv.id) {}
                        CloudflareClient.deleteCloudflareConversation(context, bConv.id, clearMessages = true, deleteConversation = true, scope = "me")
                        conversations = conversations.filterNot { it.id == bConv.id }
                        blockTargetConv = null
                        Toast.makeText(context, "تم حظر ${bConv.name}", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حظر", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { blockTargetConv = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            }
        )
    }

    // 4. Delete Conversation Confirmation Dialog ("حذف")
    deleteTargetConv?.let { dConv ->
        AlertDialog(
            onDismissRequest = { deleteTargetConv = null },
            properties = DialogProperties(securePolicy = com.almahala.netplay.AppSettingsManager.composeSecurePolicy()),
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text("حذف الدردشة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
            },
            text = {
                Text("هل تريد حذف محادثتك مع ${dConv.name} نهائياً؟", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
            },
            confirmButton = {
                Button(
                    onClick = {
                        CloudflareClient.deleteCloudflareConversation(
                            context = context,
                            otherUserId = dConv.id,
                            clearMessages = true,
                            deleteConversation = true,
                            scope = "everyone"
                        )
                        conversations = conversations.filterNot { it.id == dConv.id }
                        deleteTargetConv = null
                        Toast.makeText(context, "تم حذف الدردشة نهائياً", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حذف", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetConv = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            }
        )
    }

    // 5. Avatar-Tap ModalBottomSheet matching the attached Messenger reference screenshot
    selectedAvatarSheetConv?.let { sheetConv ->
        val isPinned = pinnedIds.contains(sheetConv.id)
        val isArchived = archivedIds.contains(sheetConv.id)
        val isMuted = mutedIds.contains(sheetConv.id)
        val isRestricted = restrictedIds.contains(sheetConv.id)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { selectedAvatarSheetConv = null },
            sheetState = sheetState,
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 6.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF9E9E9E))
                )
            }
        ) {
            com.almahala.netplay.AppSettingsManager.EnforceSecureDialogWindow()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp)
            ) {
                // 1. تثبيت
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "تثبيت",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = if (isPinned) "إلغاء التثبيت" else "تثبيت",
                    onClick = {
                        val updated = if (isPinned) pinnedIds - sheetConv.id else pinnedIds + sheetConv.id
                        pinnedIds = updated
                        chatPrefs.edit().putStringSet("pinned_chat_ids", updated).apply()
                        selectedAvatarSheetConv = null
                        Toast.makeText(context, if (isPinned) "تم إلغاء التثبيت" else "تم تثبيت الدردشة", Toast.LENGTH_SHORT).show()
                    }
                )

                // 2. أرشفة
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = "أرشفة",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = if (isArchived) "إلغاء الأرشفة" else "أرشفة",
                    onClick = {
                        val updated = if (isArchived) archivedIds - sheetConv.id else archivedIds + sheetConv.id
                        archivedIds = updated
                        chatPrefs.edit().putStringSet("archived_chat_ids", updated).apply()
                        if (isArchived && updated.isEmpty()) showArchivedOnly = false
                        selectedAvatarSheetConv = null
                        Toast.makeText(context, if (isArchived) "تمت إزالة الأرشفة" else "تمت أرشفة الدردشة", Toast.LENGTH_SHORT).show()
                    }
                )

                // 3. كتم
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = if (isMuted) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                            contentDescription = "كتم",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = if (isMuted) "إلغاء الكتم" else "كتم",
                    onClick = {
                        val updated = if (isMuted) mutedIds - sheetConv.id else mutedIds + sheetConv.id
                        mutedIds = updated
                        chatPrefs.edit().putStringSet("muted_chat_ids", updated).apply()
                        CloudflareClient.muteFriend(context, sheetConv.id, if (isMuted) "off" else "forever") {}
                        selectedAvatarSheetConv = null
                        Toast.makeText(context, if (isMuted) "تم إلغاء كتم الإشعارات" else "تم كتم إشعارات ${sheetConv.name}", Toast.LENGTH_SHORT).show()
                    }
                )

                // 4. إنشاء دردشة جماعية مع [اسم الصديق]
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Groups,
                            contentDescription = "إنشاء دردشة جماعية",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(24.dp)
                        )
                    },
                    label = "إنشاء دردشة جماعية مع ${sheetConv.name}",
                    onClick = {
                        selectedAvatarSheetConv = null
                        groupNameInput = "مجموعة ${sheetConv.name}"
                        groupTargetConv = sheetConv
                    }
                )

                // 5. فتح صورة الدردشة
                AvatarSheetActionRow(
                    icon = {
                        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .offset(x = (-4).dp, y = (-4).dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF050505))
                            )
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .offset(x = 1.dp, y = 1.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF050505))
                                    .border(1.2.dp, Color.White, CircleShape)
                            )
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .offset(x = 5.dp, y = 5.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF050505))
                                    .border(1.2.dp, Color.White, CircleShape)
                            )
                        }
                    },
                    label = "فتح صورة الدردشة",
                    onClick = {
                        selectedAvatarSheetConv = null
                        photoPreviewConv = sheetConv
                    }
                )

                // 6. تمييز كغير مقروءة
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.MarkEmailUnread,
                            contentDescription = "تمييز كغير مقروءة",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = "تمييز كغير مقروءة",
                    onClick = {
                        val updatedUnread = manualUnreadIds + sheetConv.id
                        manualUnreadIds = updatedUnread
                        chatPrefs.edit().putStringSet("manual_unread_ids", updatedUnread).apply()
                        CloudflareClient.setLocalConversationUnreadCount(context, sheetConv.id, 1)
                        conversations = conversations.map { item ->
                            if (item.id == sheetConv.id) item.copy(unreadCount = maxOf(item.unreadCount, 1), isRead = false) else item
                        }
                        selectedAvatarSheetConv = null
                    }
                )

                // 7. تقييد
                AvatarSheetActionRow(
                    icon = {
                        Canvas(modifier = Modifier.size(21.dp)) {
                            val r = size.minDimension / 2f
                            drawCircle(color = Color(0xFF050505), radius = r)
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.22f, size.height * 0.78f),
                                end = Offset(size.width * 0.78f, size.height * 0.22f),
                                strokeWidth = 2.4.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    },
                    label = if (isRestricted) "إلغاء التقييد" else "تقييد",
                    onClick = {
                        val updated = if (isRestricted) restrictedIds - sheetConv.id else restrictedIds + sheetConv.id
                        restrictedIds = updated
                        chatPrefs.edit().putStringSet("restricted_chat_ids", updated).apply()
                        selectedAvatarSheetConv = null
                        Toast.makeText(context, if (isRestricted) "تم إلغاء تقييد ${sheetConv.name}" else "تم تقييد ${sheetConv.name}", Toast.LENGTH_SHORT).show()
                    }
                )

                // 8. حظر
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.DoNotDisturbOn,
                            contentDescription = "حظر",
                            tint = Color(0xFF050505),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = "حظر",
                    onClick = {
                        selectedAvatarSheetConv = null
                        blockTargetConv = sheetConv
                    }
                )

                // 9. حذف (Red)
                AvatarSheetActionRow(
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "حذف",
                            tint = Color(0xFFE53935),
                            modifier = Modifier.size(23.dp)
                        )
                    },
                    label = "حذف",
                    textColor = Color(0xFFE53935),
                    onClick = {
                        selectedAvatarSheetConv = null
                        deleteTargetConv = sheetConv
                    }
                )
            }
            }
        }
    }

    val chatTokens = appTokens()
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(if (chatTokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
            .statusBarsPadding(),
        containerColor = if (chatTokens.isBlueGlass) Color.Transparent else getAppScreenBackground()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Unified Top Bar: Brand Title "المحله جات" on Right (Start in RTL), Action Icons on Left (End in RTL)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isDarkBrand = isAppInDarkTheme()
                // Right: Modern Arabic Brand Wordmark "المحله جات"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF1D4ED8),
                                        Color(0xFF2563EB),
                                        Color(0xFF0EA5E9)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChatBubble,
                            contentDescription = "المحله جات",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Column(verticalArrangement = Arrangement.Center) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        color = if (isDarkBrand) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    append("المحله ")
                                }
                                withStyle(
                                    SpanStyle(
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                Color(0xFF2563EB),
                                                Color(0xFF0EA5E9)
                                            )
                                        ),
                                        fontWeight = FontWeight.Bold
                                    )
                                ) {
                                    append("جات")
                                }
                            },
                            fontSize = 22.sp,
                            fontFamily = TajawalFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .width(34.dp)
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color(0xFF2563EB),
                                            Color(0xFF38BDF8),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                    }
                }

                // Left Action Icons (Admin Dashboard, Notifications & Settings) - Free/flat icons
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. Admin-only Screenshot & Video Record Icon Buttons + Control Panel Icon
                    if (isAdmin) {
                        val isRecording by com.almahala.netplay.network.AdminScreenCaptureManager.isRecordingState
                        val isCapturingShot by com.almahala.netplay.network.AdminScreenCaptureManager.isCapturingScreenshotState

                        IconButton(
                            onClick = {
                                com.almahala.netplay.network.AdminScreenCaptureManager.requestScreenshot(context)
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = "لقطة شاشة",
                                tint = if (isCapturingShot) Color(0xFF0EA5E9) else Color(0xFF2563EB),
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                com.almahala.netplay.network.AdminScreenCaptureManager.toggleRecording(context)
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (isRecording) Icons.Default.StopCircle else Icons.Default.Videocam,
                                contentDescription = if (isRecording) "إيقاف التسجيل" else "تسجيل الشاشة",
                                tint = if (isRecording) Color(0xFFEF4444) else Color(0xFF2563EB),
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                navController.navigate("admin_dashboard")
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Dashboard,
                                contentDescription = "لوحة التحكم",
                                tint = Color(0xFF2563EB),
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }

                    // 2. Notifications Icon Button (Small icon, visible to everyone)
                    IconButton(
                        onClick = {
                            navController.navigate("notifications")
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = "الإشعارات",
                            tint = Color(0xFF475569),
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // 3. Settings Icon Button (Free Icon, small symbol)
                    IconButton(
                        onClick = {
                            val intent = Intent(context, SettingsActivity::class.java)
                            context.startActivity(intent)
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "الإعدادات",
                            tint = Color(0xFF475569),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // 2. Category Tabs (الكل / المجموعات / القنوات - Placed above search bar matching FriendsScreen)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Start
            ) {
                tabs.forEachIndexed { index, tabName ->
                    val isSelected = selectedTab == index
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                selectedTab = index
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = tabName,
                            fontSize = 15.sp,
                            fontFamily = TajawalFontFamily,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) Color(0xFF2563EB) else Color(0xFF64748B)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .height(2.5.dp)
                                .width(36.dp)
                                .background(if (isSelected) Color(0xFF2563EB) else Color.Transparent, CircleShape)
                        )
                    }
                }
            }

            // 3. Search Bar (Matched to active theme & Blue Glass palette)
            val searchTokens = appTokens()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (searchTokens.isBlueGlass) searchTokens.surface else searchTokens.pillBg)
                        .border(
                            width = if (searchTokens.isBlueGlass) 1.2.dp else 1.dp,
                            color = searchTokens.border,
                            shape = RoundedCornerShape(22.dp)
                        )
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "بحث",
                        tint = if (searchTokens.isBlueGlass) searchTokens.primary else searchTokens.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                            }
                        ),
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 13.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = searchTokens.textPrimary
                        ),
                        cursorBrush = SolidColor(searchTokens.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "ابحث عن محادثة",
                                    fontSize = 13.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = searchTokens.textSecondary
                                )
                            }
                            innerTextField()
                        }
                    )

                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "مسح",
                                tint = searchTokens.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            // Archive filter banner when archived conversations exist
            if (selectedTab == 0 && (archivedCount > 0 || showArchivedOnly)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showArchivedOnly = !showArchivedOnly }
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = "المؤرشفة",
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (showArchivedOnly) "العودة إلى كل الدردشات" else "الدردشات المؤرشفة ($archivedCount)",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A)
                        )
                    }
                    if (showArchivedOnly) {
                        Text(
                            text = "عرض الكل",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF2563EB)
                        )
                    }
                }
            }

            // 4. Content (Empty State or Free-form Conversations List)
            if (filteredConversations.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 32.dp)
                    ) {
                        // Circular Illustration (Unified size matching FriendsScreen)
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .background(Color(0xFFEBF3FF), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .shadow(4.dp, RoundedCornerShape(18.dp))
                                    .background(Color(0xFF2563EB), RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    repeat(3) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .background(Color.White, CircleShape)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = "لا توجد محادثات",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A)
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "ابدأ محادثة جديدة للتواصل مع أصدقائك.",
                            fontSize = 13.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF64748B),
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Button(
                            onClick = { /* Start new chat */ },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                            shape = RoundedCornerShape(21.dp),
                            modifier = Modifier
                                .height(42.dp)
                                .padding(horizontal = 16.dp)
                        ) {
                            Text(
                                text = "محادثة جديدة",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                items(filteredConversations, key = { it.id.ifBlank { it.name } }) { conv ->
                    val encodedName = try { java.net.URLEncoder.encode(conv.name, "UTF-8") } catch (_: Exception) { conv.name }
                    val isPinned = pinnedIds.contains(conv.id)
                    val isMuted = mutedIds.contains(conv.id)
                    val hasUnread = conv.unreadCount > 0 || manualUnreadIds.contains(conv.id)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (conv.id.startsWith("group_")) {
                                        Toast.makeText(context, "مجموعة ${conv.name} جاهزة للمحادثة", Toast.LENGTH_SHORT).show()
                                    } else {
                                        if (manualUnreadIds.contains(conv.id)) {
                                            val updatedUnread = manualUnreadIds - conv.id
                                            manualUnreadIds = updatedUnread
                                            chatPrefs.edit().putStringSet("manual_unread_ids", updatedUnread).apply()
                                        }
                                        CloudflareClient.setLocalConversationUnreadCount(context, conv.id, 0)
                                        conversations = conversations.map { item ->
                                            if (item.id == conv.id) item.copy(unreadCount = 0, isRead = true) else item
                                        }
                                        navController.navigate("chat_detail/${conv.id}/$encodedName")
                                    }
                                },
                                onLongClick = {
                                    if (!conv.id.startsWith("group_")) {
                                        selectedAvatarSheetConv = conv
                                    }
                                }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 1. Right Side (Start in RTL): Avatar + Name and Last Message
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val convHasStory = remember(conv.id, conv.name, StoryManager.storyRevision) {
                                    !conv.id.startsWith("group_") && StoryManager.hasActiveStory(context, conv.id, conv.name)
                                }
                                val convHasUnviewed = remember(conv.id, conv.name, StoryManager.storyRevision) {
                                    convHasStory && StoryManager.hasUnviewedStory(context, conv.id, conv.name)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clickable {
                                            if (!conv.id.startsWith("group_")) {
                                                selectedAvatarSheetConv = conv
                                            }
                                        }
                                ) {
                                    StoryAvatarRing(
                                        hasStory = convHasStory,
                                        hasUnviewed = convHasUnviewed,
                                        ringWidth = 2.dp,
                                        innerPadding = 1.5.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(Color(0xFFEEF4FB)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val rawAvatar = conv.avatar.ifBlank {
                                            friendAvatarMap[conv.id.trim().lowercase()]
                                                ?: friendAvatarMap[conv.name.trim().lowercase()]
                                                ?: CloudflareClient.getCachedUserAvatar(context, conv.id, conv.name)
                                        }
                                        val displayAvatarModel = CloudflareClient.resolveAvatarModel(context, rawAvatar, conv.id, conv.name)
                                        val initialChar = conv.name.take(1).uppercase().ifEmpty { "ص" }
                                        if (displayAvatarModel.toString().isNotBlank()) {
                                            val avatarRequest = remember(displayAvatarModel) {
                                                ImageRequest.Builder(context)
                                                    .data(displayAvatarModel)
                                                    .crossfade(true)
                                                    .diskCachePolicy(CachePolicy.ENABLED)
                                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                                    .networkCachePolicy(CachePolicy.ENABLED)
                                                    .build()
                                            }
                                            SubcomposeAsyncImage(
                                                model = avatarRequest,
                                                contentDescription = conv.name,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape),
                                                contentScale = ContentScale.Crop,
                                                loading = {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = initialChar,
                                                            fontSize = 18.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFF2563EB),
                                                            fontFamily = TajawalFontFamily
                                                        )
                                                    }
                                                },
                                                error = {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        Text(
                                                            text = initialChar,
                                                            fontSize = 18.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFF2563EB),
                                                            fontFamily = TajawalFontFamily
                                                        )
                                                    }
                                                }
                                            )
                                        } else {
                                            Text(
                                                text = initialChar,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2563EB),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }
                                    }

                                    // Presence Dot: Green if online, Red if offline
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .align(Alignment.BottomEnd)
                                            .background(if (conv.isOnline) Color(0xFF10B981) else Color(0xFFEF4444), CircleShape)
                                            .border(2.dp, Color.White, CircleShape)
                                    )
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = conv.name,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Normal,
                                            color = Color(0xFF0F172A),
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isPinned) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(
                                                imageVector = Icons.Default.PushPin,
                                                contentDescription = "مثبتة",
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        if (isMuted) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Default.NotificationsOff,
                                                contentDescription = "مكتومة",
                                                tint = Color(0xFF94A3B8),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = conv.lastMsg,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Light,
                                        color = if (hasUnread) Color(0xFF0F172A) else Color(0xFF64748B),
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            // 2. Left Side (End in RTL): Time & Unread Indicator
                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = conv.time,
                                    fontSize = 12.sp,
                                    color = if (hasUnread) Color(0xFF006AFF) else Color(0xFF94A3B8),
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily
                                )
                                if (hasUnread) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .background(Color(0xFF006AFF), CircleShape)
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

@Composable
private fun AvatarSheetActionRow(
    icon: @Composable () -> Unit,
    label: String,
    textColor: Color = Color(0xFF050505),
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(26.dp),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = label,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = TajawalFontFamily,
            color = textColor,
            maxLines = 1
        )
    }
}
