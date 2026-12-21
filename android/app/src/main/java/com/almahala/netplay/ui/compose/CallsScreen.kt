package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.CallActivity
import com.almahala.netplay.network.CloudflareClient
import org.json.JSONArray
import org.json.JSONObject

enum class CallStatus(val label: String) {
    OUTGOING("مكالمة صادرة"),
    INCOMING("مكالمة واردة"),
    MISSED("فائتة")
}

data class RealCallRecord(
    val id: String,
    val name: String,
    val avatar: String,
    val time: String,
    val isVideo: Boolean,
    val status: CallStatus,
    val timestamp: Long = System.currentTimeMillis()
)

object CallHistoryManager {
    private const val PREFS_NAME = "call_history_prefs"
    private const val KEY_HISTORY = "history_records"

    private fun saveList(context: Context, list: List<RealCallRecord>) {
        val array = JSONArray()
        for (r in list.take(100)) {
            val obj = JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("avatar", r.avatar)
                put("time", r.time)
                put("isVideo", r.isVideo)
                put("status", r.status.name)
                put("timestamp", r.timestamp)
            }
            array.put(obj)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    fun getHistory(context: Context): List<RealCallRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        val list = mutableListOf<RealCallRecord>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val statusStr = obj.optString("status", "OUTGOING")
                val status = try { CallStatus.valueOf(statusStr) } catch (_: Exception) { CallStatus.OUTGOING }
                val timeStr = obj.optString("time")
                val timestamp = obj.optLong("timestamp", System.currentTimeMillis() - i * 60000L)
                list.add(
                    RealCallRecord(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        avatar = obj.optString("avatar"),
                        time = timeStr,
                        isVideo = obj.optBoolean("isVideo", false),
                        status = status,
                        timestamp = timestamp
                    )
                )
            }
        } catch (_: Exception) {}
        return list.sortedByDescending { it.timestamp }
    }

    fun addRecord(context: Context, record: RealCallRecord) {
        val current = getHistory(context).toMutableList()
        current.removeAll { it.id == record.id || (it.name == record.name && Math.abs(it.timestamp - record.timestamp) < 5000L) }
        current.add(0, record)
        saveList(context, current)
    }

    fun deleteRecord(context: Context, recordId: String) {
        val current = getHistory(context).filterNot { it.id == recordId }
        saveList(context, current)
    }

    fun deleteRecords(context: Context, recordIds: Set<String>) {
        if (recordIds.isEmpty()) return
        val current = getHistory(context).filterNot { recordIds.contains(it.id) }
        saveList(context, current)
    }

    fun clearMissed(context: Context) {
        val current = getHistory(context).filterNot { it.status == CallStatus.MISSED }
        saveList(context, current)
    }

    fun clearAll(context: Context) {
        saveList(context, emptyList())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CallsScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = appTokens()
    var selectedTab by remember { mutableStateOf(0) } // 0: الكل, 1: الفائتة
    val tabs = listOf("الكل", "الفائتة")
    var callRecords by remember { mutableStateOf<List<RealCallRecord>>(emptyList()) }
    var friendAvatarMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actionTargetCall by remember { mutableStateOf<RealCallRecord?>(null) }
    var confirmClearMode by remember { mutableStateOf<String?>(null) } // "all", "missed", "selected"

    fun refreshHistory() {
        callRecords = CallHistoryManager.getHistory(context)
    }

    fun placeCall(call: RealCallRecord) {
        val resolvedId = CloudflareClient.resolveCallTargetId(context, call.name, call.name)
        if (CloudflareClient.isSelfUserIdentifier(context, resolvedId, call.name)) {
            Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
            return
        }
        if (CallActivity.isCallActive || com.almahala.netplay.network.CallSignalingManager.currentSession != null) {
            Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
            return
        }
        if (!CloudflareClient.canCommunicateWithUser(context, resolvedId, call.name)) {
            Toast.makeText(context, "يجب قبول طلب الصداقة أولاً لإجراء مكالمة", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(context, CallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("callID", "call_${resolvedId.hashCode()}_${System.currentTimeMillis()}")
            putExtra("isVideo", call.isVideo)
            putExtra("isIncoming", false)
            putExtra("targetUserId", resolvedId)
            putExtra("targetUserName", call.name)
            putExtra("targetUserAvatar", call.avatar)
        }
        context.startActivity(intent)
    }

    LaunchedEffect(Unit) {
        refreshHistory()
        CloudflareClient.getFriendsList(context) { friends ->
            if (friends.isNotEmpty()) {
                val map = mutableMapOf<String, String>()
                friends.forEach { f ->
                    val norm = CloudflareClient.normalizeAvatarUrl(context, f.avatarUrl)
                    if (norm.isNotBlank()) {
                        if (f.id.isNotBlank()) map[f.id.trim().lowercase()] = norm
                        if (f.username.isNotBlank()) map[f.username.trim().lowercase()] = norm
                        if (f.name.isNotBlank()) map[f.name.trim().lowercase()] = norm
                    }
                }
                if (map.isNotEmpty()) friendAvatarMap = friendAvatarMap + map
            }
        }
    }

    LaunchedEffect(callRecords) {
        callRecords.forEach { rec ->
            val key = rec.name.trim().lowercase()
            val curNorm = CloudflareClient.normalizeAvatarUrl(context, rec.avatar)
            if (curNorm.isBlank() && key.isNotBlank() && friendAvatarMap[key].isNullOrBlank()) {
                CloudflareClient.fetchUserAvatarAndStatus(context, "", rec.name) { fetched, _ ->
                    if (fetched.isNotBlank()) {
                        friendAvatarMap = friendAvatarMap + (key to fetched)
                    }
                }
            }
        }
    }

    val filteredCalls = callRecords.filter {
        if (selectedTab == 1) it.status == CallStatus.MISSED else true
    }
    val missedCount = callRecords.count { it.status == CallStatus.MISSED }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(if (tokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
                .statusBarsPadding()
        ) {
            // 1. Top Bar or Multi-Select Action Bar
            if (isSelectionMode) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.borderStrong),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = {
                                    isSelectionMode = false
                                    selectedIds = emptySet()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إلغاء", tint = tokens.textPrimary)
                            }
                            Text(
                                text = "محدد (${selectedIds.size})",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Normal,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textPrimary
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    selectedIds = if (selectedIds.size == filteredCalls.size && filteredCalls.isNotEmpty()) {
                                        emptySet()
                                    } else {
                                        filteredCalls.map { it.id }.toSet()
                                    }
                                }
                            ) {
                                Text(
                                    text = if (selectedIds.size == filteredCalls.size && filteredCalls.isNotEmpty()) "إلغاء الكل" else "تحديد الكل",
                                    fontSize = 12.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.primary
                                )
                            }

                            Surface(
                                onClick = {
                                    if (selectedIds.isNotEmpty()) confirmClearMode = "selected"
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selectedIds.isNotEmpty()) Color(0xFFEF4444).copy(alpha = 0.12f) else tokens.pillBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "حذف",
                                        tint = if (selectedIds.isNotEmpty()) Color(0xFFDC2626) else tokens.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "حذف",
                                        fontSize = 12.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = if (selectedIds.isNotEmpty()) Color(0xFFDC2626) else tokens.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "المكالمات",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textPrimary
                    )

                    if (filteredCalls.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                onClick = { isSelectionMode = true },
                                shape = RoundedCornerShape(14.dp),
                                color = tokens.surface,
                                border = BorderStroke(1.dp, tokens.border)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircleOutline,
                                        contentDescription = "تحديد",
                                        tint = tokens.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "تحديد",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Normal,
                                        fontFamily = TajawalFontFamily,
                                        color = tokens.textPrimary
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    confirmClearMode = if (selectedTab == 1) "missed" else "all"
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFFEF4444).copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.25f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = "مسح",
                                        tint = Color(0xFFDC2626),
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = if (selectedTab == 1) "مسح الفائتة" else "مسح الكل",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Normal,
                                        fontFamily = TajawalFontFamily,
                                        color = Color(0xFFDC2626)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Category Tabs (الكل / الفائتة)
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
                                isSelectionMode = false
                                selectedIds = emptySet()
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = tabName,
                                fontSize = 15.sp,
                                fontFamily = TajawalFontFamily,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Light,
                                color = if (isSelected) tokens.primary else tokens.textSecondary
                            )
                            if (index == 1 && missedCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .background(Color(0xFFEF4444), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "$missedCount",
                                        color = Color.White,
                                        fontSize = 10.5.sp,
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
                                .background(
                                    if (isSelected) Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primaryDark))
                                    else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)),
                                    CircleShape
                                )
                        )
                    }
                }
            }

            // 3. Content (Empty State or Sleek Blue Glass Call Rows — NO Add Number Button!)
            if (filteredCalls.isEmpty()) {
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
                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .background(tokens.primarySoft, CircleShape)
                                .border(1.2.dp, tokens.border, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(66.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (selectedTab == 1) Icons.Default.PhoneMissed else Icons.Default.Call,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = if (selectedTab == 1) "لا توجد مكالمات فائتة" else "لا توجد مكالمات",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Normal,
                            fontFamily = TajawalFontFamily,
                            color = tokens.textPrimary
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = if (selectedTab == 1) "جميع مكالماتك الفائتة ستظهر هنا." else "ستظهر مكالماتك هنا عند إجرائها مع أصدقائك.",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Light,
                            fontFamily = TajawalFontFamily,
                            color = tokens.textSecondary,
                            textAlign = TextAlign.Center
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
                    items(filteredCalls, key = { it.id }) { call ->
                        val isSelected = selectedIds.contains(call.id)
                        val callHasStory = remember(call.name, StoryManager.storyRevision) {
                            StoryManager.hasActiveStory(context, "", call.name)
                        }
                        val callHasUnviewed = remember(call.name, StoryManager.storyRevision) {
                            callHasStory && StoryManager.hasUnviewedStory(context, "", call.name)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isSelected) tokens.primarySoft.copy(alpha = 0.65f) else Color.Transparent
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedIds = if (isSelected) selectedIds - call.id else selectedIds + call.id
                                        } else {
                                            actionTargetCall = call
                                        }
                                    },
                                    onLongClick = {
                                        isSelectionMode = true
                                        selectedIds = selectedIds + call.id
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isSelectionMode) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            selectedIds = if (checked) selectedIds + call.id else selectedIds - call.id
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = tokens.primary),
                                        modifier = Modifier.padding(end = 6.dp)
                                    )
                                }

                                // Avatar with thin soft-blue story ring + presence dot
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.size(50.dp)) {
                                        StoryAvatarRing(
                                            hasStory = callHasStory,
                                            hasUnviewed = callHasUnviewed,
                                            ringWidth = 2.dp,
                                            innerPadding = 1.5.dp,
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(tokens.primarySoft),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                val cleanCallAvatar = CloudflareClient.normalizeAvatarUrl(context, call.avatar)
                                                    .ifBlank { friendAvatarMap[call.name.trim().lowercase()].orEmpty() }
                                                    .ifBlank { CloudflareClient.getCachedUserAvatar(context, null, call.name) }
                                                val displayCallAvatar = CloudflareClient.resolveAvatarModel(context, cleanCallAvatar, null, call.name)
                                                val initialChar = call.name.take(1).uppercase().ifEmpty { "ص" }
                                                if (displayCallAvatar.toString().isNotBlank()) {
                                                    val avatarRequest = remember(displayCallAvatar) {
                                                        ImageRequest.Builder(context)
                                                            .data(displayCallAvatar)
                                                            .crossfade(true)
                                                            .diskCachePolicy(CachePolicy.ENABLED)
                                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                                            .networkCachePolicy(CachePolicy.ENABLED)
                                                            .build()
                                                    }
                                                    SubcomposeAsyncImage(
                                                        model = avatarRequest,
                                                        contentDescription = call.name,
                                                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                                                        contentScale = ContentScale.Crop,
                                                        loading = {
                                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                Text(initialChar, fontSize = 17.sp, fontWeight = FontWeight.Normal, color = tokens.primary, fontFamily = TajawalFontFamily)
                                                            }
                                                        },
                                                        error = {
                                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                Text(initialChar, fontSize = 17.sp, fontWeight = FontWeight.Normal, color = tokens.primary, fontFamily = TajawalFontFamily)
                                                            }
                                                        }
                                                    )
                                                } else {
                                                    Text(initialChar, fontSize = 17.sp, fontWeight = FontWeight.Normal, color = tokens.primary, fontFamily = TajawalFontFamily)
                                                }
                                            }
                                        }

                                        val isCallUserOnline = remember(call.name) {
                                            CloudflareClient.getLocalFriends(context).find { it.name.equals(call.name, ignoreCase = true) }?.isOnline ?: false
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(11.dp)
                                                .align(Alignment.BottomEnd)
                                                .background(if (isCallUserOnline) Color(0xFF10B981) else Color(0xFFEF4444), CircleShape)
                                                .border(1.8.dp, Color.White, CircleShape)
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(14.dp))

                                    Column {
                                        Text(
                                            text = call.name,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Normal,
                                            color = if (call.status == CallStatus.MISSED) Color(0xFFDC2626) else tokens.textPrimary,
                                            fontFamily = TajawalFontFamily,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(
                                                imageVector = when (call.status) {
                                                    CallStatus.MISSED -> Icons.Default.CallMissed
                                                    CallStatus.INCOMING -> Icons.Default.CallReceived
                                                    CallStatus.OUTGOING -> Icons.Default.CallMade
                                                },
                                                contentDescription = null,
                                                tint = if (call.status == CallStatus.MISSED) Color(0xFFEF4444) else tokens.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "${call.status.label} • ${call.time}",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Light,
                                                color = if (call.status == CallStatus.MISSED) Color(0xFFEF4444) else tokens.textSecondary,
                                                fontFamily = TajawalFontFamily
                                            )
                                        }
                                    }
                                }

                                if (!isSelectionMode) {
                                    Surface(
                                        onClick = { placeCall(call) },
                                        shape = CircleShape,
                                        color = tokens.primarySoft,
                                        border = BorderStroke(1.dp, tokens.border),
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                                                contentDescription = "اتصال",
                                                tint = tokens.primary,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(start = 84.dp, end = 20.dp),
                                thickness = 0.6.dp,
                                color = tokens.border.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
        }
    }

    // Contextual Row Action Dialog (Delete / Select / Call)
    actionTargetCall?.let { call ->
        AlertDialog(
            onDismissRequest = { actionTargetCall = null },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = call.name,
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Normal,
                    color = tokens.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlueGlassPrimaryButton(
                        text = if (call.isVideo) "مكالمة فيديو" else "مكالمة صوتية",
                        icon = if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                        height = 42.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            actionTargetCall = null
                            placeCall(call)
                        }
                    )
                    BlueGlassSecondaryButton(
                        text = "تحديد عدة مكالمات",
                        icon = Icons.Default.CheckCircleOutline,
                        height = 42.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            isSelectionMode = true
                            selectedIds = setOf(call.id)
                            actionTargetCall = null
                        }
                    )
                    BlueGlassSecondaryButton(
                        text = "حذف هذه المكالمة",
                        icon = Icons.Default.Delete,
                        height = 42.dp,
                        contentColor = Color(0xFFDC2626),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            CallHistoryManager.deleteRecord(context, call.id)
                            refreshHistory()
                            actionTargetCall = null
                            Toast.makeText(context, "تم حذف المكالمة من السجل", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTargetCall = null }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            }
        )
    }

    // Confirm Delete/Clear Dialog
    confirmClearMode?.let { mode ->
        val titleText = when (mode) {
            "missed" -> "مسح المكالمات الفائتة"
            "selected" -> "حذف المكالمات المحددة"
            else -> "مسح سجل المكالمات"
        }
        val bodyText = when (mode) {
            "missed" -> "هل تريد حذف جميع المكالمات الفائتة نهائياً من السجل؟"
            "selected" -> "هل تريد حذف ${selectedIds.size} مكالمة محددة من السجل؟"
            else -> "هل تريد مسح جميع المكالمات نهائياً من السجل؟"
        }
        AlertDialog(
            onDismissRequest = { confirmClearMode = null },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(titleText, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Text(bodyText, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Light, color = tokens.textSecondary)
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (mode) {
                            "missed" -> CallHistoryManager.clearMissed(context)
                            "selected" -> {
                                CallHistoryManager.deleteRecords(context, selectedIds)
                                isSelectionMode = false
                                selectedIds = emptySet()
                            }
                            else -> CallHistoryManager.clearAll(context)
                        }
                        refreshHistory()
                        confirmClearMode = null
                        Toast.makeText(context, "تم الحذف بنجاح", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("تأكيد الحذف", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMode = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            }
        )
    }
}
