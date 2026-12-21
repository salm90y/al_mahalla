package com.almahala.netplay.ui.compose

import android.content.Context
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.CallActivity
import com.almahala.netplay.SettingsActivity
import com.almahala.netplay.network.CloudflareClient
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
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

    fun getHistory(context: Context): List<RealCallRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        val list = mutableListOf<RealCallRecord>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val statusStr = obj.optString("status", "OUTGOING")
                val status = try { CallStatus.valueOf(statusStr) } catch (e: Exception) { CallStatus.OUTGOING }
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
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list.sortedByDescending { it.timestamp }
    }

    fun addRecord(context: Context, record: RealCallRecord) {
        val current = getHistory(context).toMutableList()
        current.removeAll { it.id == record.id || (it.name == record.name && Math.abs(it.timestamp - record.timestamp) < 5000L) }
        current.add(0, record)
        val array = JSONArray()
        for (r in current.take(50)) {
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
}

@Composable
fun CallsScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(0) } // 0: الكل, 1: الفائتة
    val tabs = listOf("الكل", "الفائتة")
    var searchQuery by remember { mutableStateOf("") }
    var callRecords by remember { mutableStateOf<List<RealCallRecord>>(emptyList()) }
    var friendAvatarMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showStartCallDialog by remember { mutableStateOf(false) }

    fun refreshHistory() {
        callRecords = CallHistoryManager.getHistory(context)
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
        val matchTab = if (selectedTab == 1) it.status == CallStatus.MISSED else true
        val matchSearch = searchQuery.isEmpty() || it.name.contains(searchQuery, ignoreCase = true)
        matchTab && matchSearch
    }

    if (showStartCallDialog) {
        var inputName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showStartCallDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                AppSettingsManager.EnforceSecureDialogWindow()
                Button(
                    onClick = {
                        val nameToCall = inputName.trim()
                        if (nameToCall.isEmpty()) {
                            Toast.makeText(context, "يرجى إدخال اسم أو معرف الصديق", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val resolvedId = CloudflareClient.resolveCallTargetId(context, nameToCall, nameToCall)
                        if (CloudflareClient.isSelfUserIdentifier(context, resolvedId, nameToCall)) {
                            Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (com.almahala.netplay.CallActivity.isCallActive || com.almahala.netplay.network.CallSignalingManager.currentSession != null) {
                            Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (!CloudflareClient.canCommunicateWithUser(context, resolvedId, nameToCall)) {
                            Toast.makeText(context, "يجب قبول طلب الصداقة أولاً لإجراء مكالمة", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val intent = Intent(context, CallActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            putExtra("callID", "call_${System.currentTimeMillis()}")
                            putExtra("isVideo", false)
                            putExtra("targetUserId", resolvedId)
                            putExtra("targetUserName", nameToCall)
                        }
                        showStartCallDialog = false
                        context.startActivity(intent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                ) {
                    Text("اتصال الآن", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartCallDialog = false }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = Color(0xFF64748B))
                }
            },
            title = {
                Text("بدء مكالمة جديدة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = appTokens().textPrimary)
            },
            text = {
                val dlgTok = appTokens()
                OutlinedTextField(
                    value = inputName,
                    onValueChange = { inputName = it },
                    placeholder = { Text("أدخل اسم الصديق", fontFamily = TajawalFontFamily, color = dlgTok.textSecondary) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = dlgTok.textPrimary,
                        unfocusedTextColor = dlgTok.textPrimary,
                        focusedContainerColor = dlgTok.pillBg,
                        unfocusedContainerColor = dlgTok.pillBg,
                        focusedBorderColor = dlgTok.primary,
                        unfocusedBorderColor = dlgTok.border,
                        cursorColor = dlgTok.primary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            containerColor = appTokens().dialogContainer,
            shape = RoundedCornerShape(20.dp)
        )
    }

    val callsTokens = appTokens()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (callsTokens.isBlueGlass) Color.Transparent else getAppScreenBackground())
            .statusBarsPadding()
    ) {
        // 1. Unified Top Bar: Title "المكالمات"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Title "المكالمات"
            Text(
                text = "المكالمات",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = callsTokens.textPrimary
            )
        }

        // 2. Category Tabs (الكل / الفائتة - Starts with الكل on Right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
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

        // 4. Content (Empty State or Calls List)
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
                    // Circular Illustration
                    Box(
                        modifier = Modifier
                            .size(130.dp)
                            .background(Color(0xFFEBF3FF), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .shadow(8.dp, RoundedCornerShape(22.dp))
                                .background(Color(0xFF2563EB), RoundedCornerShape(22.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Call,
                                contentDescription = "Calls",
                                tint = Color.White,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    Text(
                        text = "لا توجد مكالمات",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF0F172A)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "ستظهر مكالماتك هنا عند إجرائها .",
                        fontSize = 14.sp,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF64748B),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(28.dp))

                    Button(
                        onClick = { showStartCallDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .padding(horizontal = 16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "بدء مكالمة",
                            fontSize = 15.sp,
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
                items(filteredCalls) { call ->
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Right Side (Start in RTL): Avatar + Name & Subtitle
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(Color(0xFFEEF4FB)),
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

                                    // Presence Dot: Green if online, Red if offline
                                    val isCallUserOnline = remember(call.name) {
                                        CloudflareClient.getLocalFriends(context).find { it.name.equals(call.name, ignoreCase = true) }?.isOnline ?: false
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .align(Alignment.BottomEnd)
                                            .background(if (isCallUserOnline) Color(0xFF10B981) else Color(0xFFEF4444), CircleShape)
                                            .border(2.dp, Color.White, CircleShape)
                                    )
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column {
                                    Text(
                                        text = call.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF0F172A),
                                        fontFamily = TajawalFontFamily
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = "${call.status.label} • ${call.time}",
                                        fontSize = 12.sp,
                                        color = if (call.status == CallStatus.MISSED) Color(0xFFEF4444) else Color(0xFF64748B),
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }

                            // Left Side (End in RTL): Call action button
                            IconButton(
                                onClick = {
                                    val resolvedId = CloudflareClient.resolveCallTargetId(context, call.name, call.name)
                                    if (CloudflareClient.isSelfUserIdentifier(context, resolvedId, call.name)) {
                                        Toast.makeText(context, "لا يمكنك الاتصال بنفسك", Toast.LENGTH_SHORT).show()
                                        return@IconButton
                                    }
                                    if (com.almahala.netplay.CallActivity.isCallActive || com.almahala.netplay.network.CallSignalingManager.currentSession != null) {
                                        Toast.makeText(context, "توجد مكالمة نشطة حالياً", Toast.LENGTH_SHORT).show()
                                        return@IconButton
                                    }
                                    if (!CloudflareClient.canCommunicateWithUser(context, resolvedId, call.name)) {
                                        Toast.makeText(context, "يجب قبول طلب الصداقة أولاً لإجراء مكالمة", Toast.LENGTH_SHORT).show()
                                        return@IconButton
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
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(Color(0xFFEEF4FB), CircleShape)
                            ) {
                                Icon(
                                    imageVector = if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                                    contentDescription = "اتصال",
                                    tint = Color(0xFF2563EB),
                                    modifier = Modifier.size(20.dp)
                                )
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
