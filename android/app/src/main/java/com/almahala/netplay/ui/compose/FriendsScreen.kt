package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.CallActivity
import com.almahala.netplay.UserManager
import com.almahala.netplay.UserProfile
import com.almahala.netplay.model.FriendItem
import com.almahala.netplay.model.FriendRequestItem
import com.almahala.netplay.network.AppUpdateManager
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private data class DeviceContactItem(
    val id: String,
    val name: String,
    val phone: String,
    val normalizedPhone: String
)

private fun loadRealDeviceContacts(context: Context): List<DeviceContactItem> {
    val result = mutableListOf<DeviceContactItem>()
    val seenPhones = HashSet<String>()
    try {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone._ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone._ID)
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val phoneIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val rawName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                val rawPhone = if (phoneIdx >= 0) cursor.getString(phoneIdx)?.trim().orEmpty() else ""
                if (rawPhone.isBlank()) continue
                val normalized = rawPhone.replace(Regex("[^0-9+]"), "")
                val dedupKey = normalized.takeLast(9).ifBlank { normalized }
                if (dedupKey.isBlank() || !seenPhones.add(dedupKey)) continue
                val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else dedupKey
                result.add(
                    DeviceContactItem(
                        id = id.ifBlank { dedupKey },
                        name = rawName.ifBlank { rawPhone },
                        phone = rawPhone,
                        normalizedPhone = normalized
                    )
                )
            }
        }
    } catch (_: SecurityException) {
        return emptyList()
    } catch (_: Exception) {
        return emptyList()
    }
    return result.sortedBy { it.name.lowercase() }
}

@Composable
fun FriendsScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var selectedTab by remember { mutableStateOf(0) } // 0: الأصدقاء, 1: طلبات الصداقة, 2: جهات الاتصال
    val tabs = listOf("الأصدقاء", "طلبات الصداقة", "جهات الاتصال")
    var friendsSearchQuery by remember { mutableStateOf("") }
    var friendsList by remember { mutableStateOf<List<FriendItem>>(CloudflareClient.getLocalFriends(context)) }
    var requestsList by remember { mutableStateOf<List<FriendRequestItem>>(CloudflareClient.getLocalIncomingRequests(context)) }

    var hasContactsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var deviceContacts by remember { mutableStateOf<List<DeviceContactItem>>(emptyList()) }
    var registeredByPhone by remember { mutableStateOf<Map<String, UserProfile>>(emptyMap()) }
    var isLoadingContacts by remember { mutableStateOf(false) }
    var showQrScannerDialog by remember { mutableStateOf(false) }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasContactsPermission = granted
        if (!granted) {
            Toast.makeText(context, "يرجى السماح بصلاحية جهات الاتصال لعرض الأرقام المحفوظة", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(selectedTab, hasContactsPermission) {
        if (selectedTab == 2 && hasContactsPermission && deviceContacts.isEmpty()) {
            isLoadingContacts = true
            val loaded = withContext(Dispatchers.IO) { loadRealDeviceContacts(context) }
            deviceContacts = loaded
            isLoadingContacts = false
            if (loaded.isNotEmpty()) {
                CloudflareClient.checkRegisteredPhoneNumbers(
                    context = context,
                    normalizedPhones = loaded.map { it.normalizedPhone }
                ) { matched ->
                    if (matched.isNotEmpty()) {
                        registeredByPhone = registeredByPhone + matched
                    }
                }
            }
        }
    }

    // Thin search state directly below friend requests / tabs
    var accountSearchText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<UserProfile>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var sentRequests by remember { mutableStateOf<Set<String>>(emptySet()) }

    val currentUserProfile = UserManager.getCurrentUser(context)
    val currentUserId = currentUserProfile?.id ?: ""
    val currentUsername = currentUserProfile?.username ?: ""
    val isCallerAdmin = CloudflareClient.isCurrentUserAdminOrManager(context)
    var isSearchBlockedByAdmin by remember { mutableStateOf(!isCallerAdmin && (currentUserProfile?.blockFriendSearch == true)) }
    var isExactUsernameOnly by remember { mutableStateOf(!isCallerAdmin && (currentUserProfile?.exactUsernameSearchOnly != false)) }

    fun loadData() {
        CloudflareClient.getFriendsList(context) { friends ->
            if (friends != null && friends.isNotEmpty()) {
                friendsList = friends
            } else if (friendsList.isEmpty()) {
                friendsList = CloudflareClient.getLocalFriends(context)
            }
        }
        CloudflareClient.getIncomingRequests(context) { requests ->
            if (requests != null) {
                requestsList = requests
            }
        }
        val latest = UserManager.getCurrentUser(context)
        val adminNow = CloudflareClient.isCurrentUserAdminOrManager(context)
        isSearchBlockedByAdmin = !adminNow && (latest?.blockFriendSearch == true || CloudflareClient.lastSearchBlockedByAdmin)
        isExactUsernameOnly = !adminNow && (latest?.exactUsernameSearchOnly != false)
    }

    LaunchedEffect(Unit) {
        CloudflareClient.refreshCurrentUserFlags(context) {
            val latest = UserManager.getCurrentUser(context)
            val adminNow = CloudflareClient.isCurrentUserAdminOrManager(context)
            isSearchBlockedByAdmin = !adminNow && (latest?.blockFriendSearch == true)
            isExactUsernameOnly = !adminNow && (latest?.exactUsernameSearchOnly != false)
        }
        while (isActive) {
            loadData()
            delay(10000)
        }
    }

    LaunchedEffect(selectedTab) {
        loadData()
    }

    fun performAccountSearch(query: String) {
        val q = query.trim().removePrefix("@")
        if (q.isBlank() || isSearchBlockedByAdmin) {
            searchResults = emptyList()
            isSearching = false
            return
        }
        isSearching = true
    }

    LaunchedEffect(accountSearchText, isSearchBlockedByAdmin) {
        val q = accountSearchText.trim().removePrefix("@")
        if (q.isBlank()) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        if (isSearchBlockedByAdmin) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        delay(220)
        CloudflareClient.searchUsers(context, q) { success, remoteList ->
            val currentQueryNow = accountSearchText.trim().removePrefix("@")
            if (currentQueryNow.isBlank()) {
                searchResults = emptyList()
                isSearching = false
                return@searchUsers
            }
            val latestUser = UserManager.getCurrentUser(context)
            val adminNow = CloudflareClient.isCurrentUserAdminOrManager(context)
            isSearchBlockedByAdmin = !adminNow && (CloudflareClient.lastSearchBlockedByAdmin || latestUser?.blockFriendSearch == true)
            isExactUsernameOnly = !adminNow && (latestUser?.exactUsernameSearchOnly != false)

            searchResults = if (!isSearchBlockedByAdmin && success && remoteList != null) {
                remoteList.filter { user ->
                    val notMe = user.id != currentUserId && !user.username.equals(currentUsername, ignoreCase = true)
                    if (!notMe) false
                    else if (!adminNow && isExactUsernameOnly) {
                        user.username.trim().removePrefix("@").equals(currentQueryNow, ignoreCase = true)
                    } else true
                }
            } else {
                emptyList()
            }
            isSearching = false
        }
    }

    val filteredFriends = friendsList.filter {
        friendsSearchQuery.isEmpty() || it.name.contains(friendsSearchQuery, ignoreCase = true)
    }
    val filteredDeviceContacts = deviceContacts.filter {
        friendsSearchQuery.isBlank() ||
            it.name.contains(friendsSearchQuery, ignoreCase = true) ||
            it.phone.contains(friendsSearchQuery, ignoreCase = true)
    }

    val friendsTokens = appTokens()
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(if (friendsTokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
            .statusBarsPadding(),
        containerColor = if (friendsTokens.isBlueGlass) Color.Transparent else getAppScreenBackground()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Unified Top Bar: Title "الأصدقاء" + QR Scanner button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الأصدقاء",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = friendsTokens.textPrimary
                )
                Surface(
                    onClick = { showQrScannerDialog = true },
                    shape = RoundedCornerShape(14.dp),
                    color = friendsTokens.primarySoft,
                    border = BorderStroke(1.dp, friendsTokens.borderStrong)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "مسح باركود صديق",
                            tint = friendsTokens.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "إضافة بالباركود",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = TajawalFontFamily,
                            color = friendsTokens.primaryDark
                        )
                    }
                }
            }

            // 2. Category Tabs (الأصدقاء / طلبات الصداقة)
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = tabName,
                                fontSize = 14.sp,
                                fontFamily = TajawalFontFamily,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Light,
                                color = if (isSelected) friendsTokens.primary else friendsTokens.textSecondary
                            )
                            if (index == 1 && requestsList.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .background(Color(0xFFEF4444), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${requestsList.size}",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                        }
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

            // 3. Sleek themed search field matching active theme & Blue Glass
            val friendSearchTokens = appTokens()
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
                        .background(if (friendSearchTokens.isBlueGlass) friendSearchTokens.surface else friendSearchTokens.pillBg)
                        .border(
                            width = if (friendSearchTokens.isBlueGlass) 1.2.dp else 1.dp,
                            color = friendSearchTokens.border,
                            shape = RoundedCornerShape(22.dp)
                        )
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "بحث",
                        tint = if (friendSearchTokens.isBlueGlass) friendSearchTokens.primary else friendSearchTokens.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    BasicTextField(
                        value = accountSearchText,
                        onValueChange = {
                            accountSearchText = it
                            performAccountSearch(it)
                            friendsSearchQuery = it
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                performAccountSearch(accountSearchText)
                                focusManager.clearFocus()
                            }
                        ),
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 13.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = friendSearchTokens.textPrimary
                        ),
                        cursorBrush = SolidColor(friendSearchTokens.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            if (accountSearchText.isEmpty()) {
                                Text(
                                    text = when {
                                        selectedTab == 2 -> "ابحث في الأرقام المحفوظة بالاسم أو الرقم..."
                                        isSearchBlockedByAdmin -> "البحث عن الأصدقاء معطّل من الإدارة"
                                        isCallerAdmin -> "ابحث عن صديق بالاسم أو @اليوزر أو البريد..."
                                        isExactUsernameOnly -> "أدخل اسم المستخدم كاملاً (@username)..."
                                        else -> "ابحث عن صديق باليوزر..."
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isSearchBlockedByAdmin && selectedTab != 2) Color(0xFFEF4444) else friendSearchTokens.textSecondary
                                )
                            }
                            innerTextField()
                        }
                    )

                    if (accountSearchText.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                accountSearchText = ""
                                friendsSearchQuery = ""
                                searchResults = emptyList()
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "مسح",
                                tint = friendSearchTokens.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            // 4. Dropdown search results list directly below the search field (hidden on Device Contacts tab)
            AnimatedVisibility(
                visible = selectedTab != 2 && accountSearchText.isNotBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFF8FAFC))
                        .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(16.dp))
                        .padding(8.dp)
                ) {
                    if (isSearching) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF2563EB)
                            )
                        }
                    } else if (searchResults.isNotEmpty()) {
                        Text(
                            text = "نتائج البحث (${searchResults.size}):",
                            fontFamily = TajawalFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF64748B),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(searchResults, key = { it.id }) { user ->
                                val isAlreadyFriend = friendsList.any {
                                    it.id.equals(user.id, ignoreCase = true) ||
                                    it.username.equals(user.username, ignoreCase = true)
                                }
                                val isRequestSent = sentRequests.contains(user.id) || sentRequests.contains(user.username)
                                val displayName = user.fullName.ifEmpty { user.username }
                                val encodedName = try {
                                    java.net.URLEncoder.encode(displayName, "UTF-8")
                                } catch (_: Exception) {
                                    displayName
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White)
                                        .border(0.5.dp, Color(0xFFE2E8F0), RoundedCornerShape(10.dp))
                                        .clickable {
                                            navController.navigate("user_profile/${user.id}/$encodedName")
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Mini Avatar
                                    val searchAvatarModel = CloudflareClient.resolveAvatarModel(context, user.avatar, user.id, user.username)
                                    val searchInitial = displayName.take(1).uppercase().ifEmpty { "ص" }
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFEEF4FB), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (searchAvatarModel.toString().isNotBlank()) {
                                            SubcomposeAsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(searchAvatarModel)
                                                    .crossfade(true)
                                                    .diskCachePolicy(CachePolicy.ENABLED)
                                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                                    .build(),
                                                contentDescription = displayName,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape),
                                                contentScale = ContentScale.Crop,
                                                loading = {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        Text(searchInitial, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB), fontFamily = TajawalFontFamily)
                                                    }
                                                },
                                                error = {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        Text(searchInitial, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB), fontFamily = TajawalFontFamily)
                                                    }
                                                }
                                            )
                                        } else {
                                            Text(
                                                text = searchInitial,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2563EB),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(10.dp))

                                    // Display name and @username
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                navController.navigate("user_profile/${user.id}/$encodedName")
                                            }
                                    ) {
                                        Text(
                                            text = displayName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF0F172A),
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "@${user.username}",
                                            fontSize = 11.sp,
                                            color = Color(0xFF64748B),
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(6.dp))

                                    if (isAlreadyFriend) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFFECFDF5),
                                            border = BorderStroke(1.dp, Color(0xFFA7F3D0))
                                        ) {
                                            Text(
                                                text = "صديق",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF059669),
                                                fontFamily = TajawalFontFamily,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else if (isRequestSent) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .background(Color(0xFFDCFCE7), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "تم الإرسال",
                                                tint = Color(0xFF16A34A),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                val targetHandle = user.username.ifBlank { user.id }
                                                CloudflareClient.sendFriendRequest(context, targetHandle) { success, msg ->
                                                    if (success) {
                                                        sentRequests = sentRequests + user.id + user.username
                                                    }
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    loadData()
                                                }
                                            },
                                            modifier = Modifier
                                                .size(32.dp)
                                                .background(Color(0xFF2563EB), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PersonAdd,
                                                contentDescription = "إرسال طلب",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when {
                                    isSearchBlockedByAdmin -> "تم منع البحث عن الأصدقاء لهذا الحساب من قبل الإدارة"
                                    !isCallerAdmin && isExactUsernameOnly -> "اكتب اسم المستخدم كاملاً دون أي نقص للعثور على الحساب"
                                    else -> "لا يوجد حساب مسجل بهذا الاسم"
                                },
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.5.sp,
                                color = if (isSearchBlockedByAdmin) Color(0xFFDC2626) else Color(0xFF64748B),
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // 5. Main Content: Friends List, Friend Requests, or Real Saved Device Contacts
            if (selectedTab == 2) {
                if (!hasContactsPermission) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        BlueGlassSurfaceCard(
                            cornerRadius = 24.dp,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .background(friendsTokens.primarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Contacts,
                                        contentDescription = null,
                                        tint = friendsTokens.primary,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "جهات الاتصال المحفوظة",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Normal,
                                    fontFamily = TajawalFontFamily,
                                    color = friendsTokens.textPrimary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "اسمح للتطبيق بقراءة الأرقام المحفوظة على جهازك للتواصل السريع أو إرسال دعوة.",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Light,
                                    fontFamily = TajawalFontFamily,
                                    color = friendsTokens.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                BlueGlassPrimaryButton(
                                    text = "السماح بعرض جهات الاتصال",
                                    icon = Icons.Default.Contacts,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                    }
                                )
                            }
                        }
                    }
                } else if (isLoadingContacts) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = friendsTokens.primary)
                    }
                } else if (filteredDeviceContacts.isEmpty()) {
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
                            Icon(
                                imageVector = Icons.Default.Contacts,
                                contentDescription = null,
                                tint = friendsTokens.primary.copy(alpha = 0.6f),
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "لا توجد أرقام محفوظة مطابقة",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Normal,
                                fontFamily = TajawalFontFamily,
                                color = friendsTokens.textPrimary
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 92.dp)
                    ) {
                        items(filteredDeviceContacts, key = { it.id + "_" + it.normalizedPhone }) { contact ->
                            val tail10 = normalizePhoneTail(contact.normalizedPhone)
                            val tail9 = tail10.takeLast(9)
                            val matchedFriend = friendsList.firstOrNull { f ->
                                val fDigits = normalizePhoneTail(f.phone)
                                fDigits.length >= 7 && (fDigits == tail10 || fDigits.takeLast(9) == tail9)
                            }
                            val matchedServerUser = registeredByPhone[tail10] ?: registeredByPhone[tail9]
                            val isRegisteredInApp = matchedFriend != null || matchedServerUser != null
                            val appDownloadUrl = AppUpdateManager.latestUpdateState.value?.apkUrl?.takeIf { it.startsWith("https://") }
                                ?: "https://ooki-game.ahmed1986y5.workers.dev"

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(if (isRegisteredInApp) friendsTokens.primarySoft else Color(0xFFF1F5F9)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = contact.name.take(1).uppercase().ifEmpty { "#" },
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Normal,
                                            color = if (isRegisteredInApp) friendsTokens.primary else Color(0xFF64748B),
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = contact.name,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Normal,
                                            color = friendsTokens.textPrimary,
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = contact.phone,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Light,
                                            color = friendsTokens.textSecondary,
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = if (isRegisteredInApp) "مشترك في التطبيق" else "غير مشترك في التطبيق",
                                            fontSize = 11.sp,
                                            fontWeight = if (isRegisteredInApp) FontWeight.Medium else FontWeight.Light,
                                            color = if (isRegisteredInApp) Color(0xFF059669) else Color(0xFFD97706),
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                    if (isRegisteredInApp) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (matchedFriend != null) {
                                                val encodedFriendName = try {
                                                    java.net.URLEncoder.encode(matchedFriend.name.ifEmpty { matchedFriend.username }, "UTF-8")
                                                } catch (_: Exception) { matchedFriend.name }
                                                Surface(
                                                    onClick = {
                                                        val myUserId = CloudflareClient.getCurrentUserId(context)
                                                        val callRoomId = "call_" + listOf(myUserId, matchedFriend.id.ifBlank { "partner" }).sorted().joinToString("_") + "_" + System.currentTimeMillis()
                                                        val intent = Intent(context, CallActivity::class.java).apply {
                                                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                                            putExtra("callID", callRoomId)
                                                            putExtra("isVideo", false)
                                                            putExtra("isIncoming", false)
                                                            putExtra("targetUserId", matchedFriend.id)
                                                            putExtra("targetUserName", matchedFriend.name)
                                                            putExtra("targetUserAvatar", matchedFriend.avatarUrl)
                                                        }
                                                        runCatching { context.startActivity(intent) }
                                                    },
                                                    shape = CircleShape,
                                                    color = friendsTokens.primarySoft,
                                                    border = BorderStroke(1.dp, friendsTokens.border),
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(Icons.Default.Call, contentDescription = "اتصال", tint = friendsTokens.primary, modifier = Modifier.size(17.dp))
                                                    }
                                                }
                                                Button(
                                                    onClick = { navController.navigate("chat_detail/${matchedFriend.id}/$encodedFriendName") },
                                                    colors = ButtonDefaults.buttonColors(containerColor = friendsTokens.primarySoft),
                                                    shape = RoundedCornerShape(12.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                ) {
                                                    Text("مراسلة", color = friendsTokens.primary, fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            } else if (matchedServerUser != null) {
                                                val targetHandle = matchedServerUser.username.ifBlank { matchedServerUser.id }
                                                val alreadySent = sentRequests.contains(matchedServerUser.id) || sentRequests.contains(matchedServerUser.username)
                                                Button(
                                                    onClick = {
                                                        if (!alreadySent) {
                                                            CloudflareClient.sendFriendRequest(context, targetHandle) { ok, msg ->
                                                                if (ok) sentRequests = sentRequests + matchedServerUser.id + matchedServerUser.username
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                loadData()
                                                            }
                                                        }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = if (alreadySent) Color(0xFFDCFCE7) else friendsTokens.primary),
                                                    shape = RoundedCornerShape(12.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                ) {
                                                    Text(
                                                        text = if (alreadySent) "تم الطلب" else "إضافة",
                                                        color = if (alreadySent) Color(0xFF15803D) else Color.White,
                                                        fontFamily = TajawalFontFamily,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        // Strictly hide Call & Message for non-registered numbers: only Invite / Share App Link
                                        Surface(
                                            onClick = {
                                                val share = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(
                                                        Intent.EXTRA_TEXT,
                                                        "حمّل تطبيق المحلة للمحادثات والمشاهدة الجماعية من هنا:\n$appDownloadUrl"
                                                    )
                                                }
                                                runCatching { context.startActivity(Intent.createChooser(share, "إرسال رابط التطبيق إلى ${contact.name}")) }
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            color = friendsTokens.primarySoft,
                                            border = BorderStroke(1.dp, friendsTokens.borderStrong)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = "إرسال رابط التطبيق", tint = friendsTokens.primary, modifier = Modifier.size(15.dp))
                                                Text(
                                                    text = "رابط التطبيق",
                                                    color = friendsTokens.primaryDark,
                                                    fontFamily = TajawalFontFamily,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 78.dp, end = 20.dp),
                                    thickness = 0.6.dp,
                                    color = friendsTokens.border.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            } else {
            val showEmpty = (selectedTab == 0 && filteredFriends.isEmpty() && accountSearchText.isBlank()) || (selectedTab == 1 && requestsList.isEmpty())

            if (showEmpty) {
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
                        // Clean Circular Icon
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
                                Icon(
                                    imageVector = Icons.Default.People,
                                    contentDescription = "Friends",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = if (selectedTab == 0) "لا يوجد أصدقاء بعد" else "لا توجد طلبات صداقة واردة",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A)
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = if (selectedTab == 0) "يمكنك البحث عن حسابات وإرسال طلبات صداقة من شريط البحث أعلاه." else "ستظهر طلبات الصداقة الجديدة هنا فور وصولها.",
                            fontSize = 13.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF64748B),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    if (selectedTab == 0) {
                        items(filteredFriends) { friend ->
                            val encodedName = try { java.net.URLEncoder.encode(friend.name.ifEmpty { friend.username }, "UTF-8") } catch (_: Exception) { friend.name }
                            Column(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            navController.navigate("chat_detail/${friend.id}/$encodedName")
                                        }
                                        .padding(horizontal = 20.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // 1. Right Side (Start in RTL): Avatar + Name & Online Status
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                navController.navigate("user_profile/${friend.id}/$encodedName")
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val friendHasStory = remember(friend.id, friend.name, StoryManager.storyRevision) {
                                            StoryManager.hasActiveStory(context, friend.id, friend.name)
                                        }
                                        val friendHasUnviewed = remember(friend.id, friend.name, StoryManager.storyRevision) {
                                            friendHasStory && StoryManager.hasUnviewedStory(context, friend.id, friend.name)
                                        }
                                        Box(
                                            modifier = Modifier.size(50.dp)
                                        ) {
                                            StoryAvatarRing(
                                                hasStory = friendHasStory,
                                                hasUnviewed = friendHasUnviewed,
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
                                                    val friendAvatarModel = CloudflareClient.resolveAvatarModel(context, friend.avatarUrl, friend.id, friend.username)
                                                    val friendInitial = friend.name.take(1).uppercase().ifEmpty { "ص" }
                                                    if (friendAvatarModel.toString().isNotBlank()) {
                                                        SubcomposeAsyncImage(
                                                            model = ImageRequest.Builder(context)
                                                                .data(friendAvatarModel)
                                                                .crossfade(true)
                                                                .diskCachePolicy(CachePolicy.ENABLED)
                                                                .memoryCachePolicy(CachePolicy.ENABLED)
                                                                .build(),
                                                            contentDescription = friend.name,
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .clip(CircleShape),
                                                            contentScale = ContentScale.Crop,
                                                            loading = {
                                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                    Text(friendInitial, fontSize = 18.sp, fontWeight = FontWeight.Normal, color = friendsTokens.primary, fontFamily = TajawalFontFamily)
                                                                }
                                                            },
                                                            error = {
                                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                    Text(friendInitial, fontSize = 18.sp, fontWeight = FontWeight.Normal, color = friendsTokens.primary, fontFamily = TajawalFontFamily)
                                                                }
                                                            }
                                                        )
                                                    } else {
                                                        Text(
                                                            text = friendInitial,
                                                            fontSize = 18.sp,
                                                            fontWeight = FontWeight.Normal,
                                                            color = friendsTokens.primary,
                                                            fontFamily = TajawalFontFamily
                                                        )
                                                    }
                                                }
                                            }

                                            // Presence Dot (Green if online, Red if offline)
                                            Box(
                                                modifier = Modifier
                                                    .size(11.dp)
                                                    .align(Alignment.BottomEnd)
                                                    .background(if (friend.isOnline) Color(0xFF10B981) else Color(0xFFEF4444), CircleShape)
                                                    .border(1.8.dp, Color.White, CircleShape)
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(14.dp))

                                        Column {
                                            Text(
                                                text = friend.name,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Normal,
                                                color = friendsTokens.textPrimary,
                                                fontFamily = TajawalFontFamily
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = if (friend.isOnline) "متصل" else "غير متصل",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Light,
                                                color = if (friend.isOnline) Color(0xFF10B981) else Color(0xFFEF4444),
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }

                                    // 2. Left Side (End in RTL): Actions (Call icon button + Message button)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Small Call Icon Button
                                        IconButton(
                                            onClick = {
                                                try {
                                                    if (CloudflareClient.isSelfUserIdentifier(context, friend.id, friend.name)) {
                                                        Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                                                        return@IconButton
                                                    }
                                                    if (com.almahala.netplay.CallActivity.isCallActive || com.almahala.netplay.network.CallSignalingManager.currentSession != null) {
                                                        Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                                                        return@IconButton
                                                    }
                                                    val myUserId = CloudflareClient.getCurrentUserId(context)
                                                    val callRoomId = "call_" + listOf(myUserId, friend.id.ifBlank { "partner" }).sorted().joinToString("_") + "_" + System.currentTimeMillis()

                                                    val intent = Intent(context, CallActivity::class.java).apply {
                                                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                                        putExtra("callID", callRoomId)
                                                        putExtra("isVideo", false)
                                                        putExtra("isIncoming", false)
                                                        putExtra("targetUserId", friend.id)
                                                        putExtra("targetUserName", friend.name)
                                                        putExtra("targetUserAvatar", friend.avatarUrl)
                                                    }
                                                    context.startActivity(intent)
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "جارٍ الاتصال بـ ${friend.name}...", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier
                                                .size(38.dp)
                                                .background(Color(0xFFEEF4FB), CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Call,
                                                contentDescription = "اتصال",
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }

                                        // Message Button
                                        Button(
                                            onClick = {
                                                navController.navigate("chat_detail/${friend.id}/$encodedName")
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEEF4FB)),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text("مراسلة", color = Color(0xFF2563EB), fontFamily = TajawalFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 82.dp, end = 20.dp),
                                    thickness = 0.6.dp,
                                    color = Color(0xFFF1F5F9)
                                )
                            }
                        }
                    } else {
                        items(requestsList) { req ->
                            val reqDisplayName = req.fromUsername.ifEmpty { req.username }.ifEmpty { req.name }
                            val encodedReqName = try { java.net.URLEncoder.encode(reqDisplayName, "UTF-8") } catch (_: Exception) { reqDisplayName }
                            Column(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // 1. Right Side (Start in RTL): Avatar + Name & Request Subtitle
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                navController.navigate("user_profile/${req.fromUserId}/$encodedReqName")
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFEEF4FB), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val reqAvatarModel = CloudflareClient.resolveAvatarModel(context, req.avatarUrl, req.fromUserId, reqDisplayName)
                                            val reqInitial = reqDisplayName.take(1).uppercase().ifEmpty { "ص" }
                                            if (reqAvatarModel.toString().isNotBlank()) {
                                                SubcomposeAsyncImage(
                                                    model = ImageRequest.Builder(context)
                                                        .data(reqAvatarModel)
                                                        .crossfade(true)
                                                        .diskCachePolicy(CachePolicy.ENABLED)
                                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                                        .build(),
                                                    contentDescription = reqDisplayName,
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(CircleShape),
                                                    contentScale = ContentScale.Crop,
                                                    loading = {
                                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                            Text(reqInitial, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB), fontFamily = TajawalFontFamily)
                                                        }
                                                    },
                                                    error = {
                                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                            Text(reqInitial, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB), fontFamily = TajawalFontFamily)
                                                        }
                                                    }
                                                )
                                            } else {
                                                Text(
                                                    text = reqInitial,
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF2563EB),
                                                    fontFamily = TajawalFontFamily
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(14.dp))

                                        Column {
                                            Text(
                                                text = reqDisplayName,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Normal,
                                                color = friendsTokens.textPrimary,
                                                fontFamily = TajawalFontFamily
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "يريد إضافتك كصديق",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Light,
                                                color = friendsTokens.textSecondary,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }

                                    // 2. Left Side (End in RTL): Accept / Reject Buttons
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Button(
                                            onClick = {
                                                val friendToAdd = FriendItem(
                                                    id = req.fromUserId.ifEmpty { req.id },
                                                    username = reqDisplayName,
                                                    avatarUrl = req.avatarUrl,
                                                    status = "online",
                                                    createdAt = System.currentTimeMillis()
                                                )
                                                CloudflareClient.addLocalFriend(context, friendToAdd)
                                                friendsList = CloudflareClient.getLocalFriends(context)
                                                CloudflareClient.respondFriendRequest(context, req.id, "accept") { success ->
                                                    Toast.makeText(context, "تم قبول طلب الصداقة وأضيف إلى قائمة أصدقائك", Toast.LENGTH_SHORT).show()
                                                    loadData()
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text("قبول", color = Color.White, fontFamily = TajawalFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                CloudflareClient.respondFriendRequest(context, req.id, "reject") { success ->
                                                    Toast.makeText(context, "تم رفض طلب الصداقة", Toast.LENGTH_SHORT).show()
                                                    loadData()
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                                        ) {
                                            Text("رفض", color = Color(0xFF64748B), fontFamily = TajawalFontFamily, fontSize = 13.sp)
                                        }
                                    }
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 82.dp, end = 20.dp),
                                    thickness = 0.6.dp,
                                    color = Color(0xFFF1F5F9)
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }

    if (showQrScannerDialog) {
        AccountQrScannerDialog(
            onDismiss = { showQrScannerDialog = false },
            onFriendAdded = {
                loadData()
            }
        )
    }
}
