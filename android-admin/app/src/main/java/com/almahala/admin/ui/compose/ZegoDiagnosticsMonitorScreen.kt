package com.almahala.admin.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.almahala.admin.model.AdminZegoConfig
import com.almahala.admin.model.ZegoDiagnosticEntry
import com.almahala.admin.model.ZegoDiagnosticsBundle
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient
import kotlinx.coroutines.delay
import java.util.Locale

private data class ZegoRoomMonitorGroup(
    val roomId: String,
    val roomType: String,
    val participants: List<ZegoDiagnosticEntry>,
    val anomalies: List<String>,
    val latestTimestamp: Long
)

private fun isEntryPublishing(entry: ZegoDiagnosticEntry): Boolean {
    val pub = entry.publishStatus
    return pub.contains("pub=true", ignoreCase = true) ||
        pub.contains("State=PUBLISHING", ignoreCase = true) ||
        pub.contains("State=PUBLISH_REQUESTING", ignoreCase = true)
}

private fun isEntrySendingVideo(entry: ZegoDiagnosticEntry): Boolean {
    return entry.publishStatus.contains("camOn=true", ignoreCase = true)
}

private fun isEntryReceivingNothing(entry: ZegoDiagnosticEntry): Boolean {
    val play = entry.playStatus
    return play.isBlank() ||
        play.contains("NO_STREAMS", ignoreCase = true) ||
        play.contains("State=NO_PLAY", ignoreCase = true) ||
        entry.playErrorCode != 0
}

private fun analyzeRoomAnomalies(participants: List<ZegoDiagnosticEntry>): List<String> {
    val alerts = mutableListOf<String>()
    val senders = participants.filter { isEntryPublishing(it) }
    val videoSenders = participants.filter { isEntrySendingVideo(it) }

    for (p in participants) {
        val label = p.userName.ifBlank { p.userId }
        if (p.zegoConfigStatus.equals("MISSING", ignoreCase = true)) {
            alerts.add("نقص إعدادات Zego (AppID / AppSign) لدى ($label)")
        }
        if (p.loginErrorCode == 1001005) {
            alerts.add("فشل مصادقة Zego (1001005) لدى ($label): تحقق من تطابق AppID و AppSign أو أضف ServerSecret (32 حرف) وفعّل Token أدناه")
        } else if (p.loginErrorCode != 0) {
            alerts.add("فشل تسجيل دخول Zego للطرف ($label) بسبب خطأ رقم ${p.loginErrorCode} (${p.loginResult})")
        }
        if (p.publishErrorCode != 0) {
            alerts.add("فشل بث الصوت/الفيديو من الطرف ($label) — خطأ رقم ${p.publishErrorCode}")
        }
        if (p.playErrorCode != 0) {
            alerts.add("فشل استقبال البث لدى الطرف ($label) — خطأ رقم ${p.playErrorCode}")
        }
        if (p.permissionsStatus.contains("DENIED", ignoreCase = true)) {
            alerts.add("أذونات مرفوضة لدى ($label): ${p.permissionsStatus}")
        }
        if ((isEntryPublishing(p) || p.playStatus.contains("PLAYING", ignoreCase = true)) &&
            p.audioRoute.contains("MODE_NORMAL", ignoreCase = true)
        ) {
            alerts.add("تعارض مسار صوت: AudioManager لا يزال MODE_NORMAL لدى ($label)")
        }
    }

    if (senders.isNotEmpty() && participants.size > 1) {
        for (sender in senders) {
            val senderLabel = sender.userName.ifBlank { sender.userId }
            for (receiver in participants) {
                if (receiver.userId == sender.userId) continue
                if (isEntryReceivingNothing(receiver)) {
                    val recLabel = receiver.userName.ifBlank { receiver.userId }
                    alerts.add("الطرف ($senderLabel) يرسل البث، لكن الطرف ($recLabel) لم يستلمه!")
                }
            }
        }
    }

    if (videoSenders.isNotEmpty() && participants.size > 1) {
        for (sender in videoSenders) {
            val senderLabel = sender.userName.ifBlank { sender.userId }
            for (receiver in participants) {
                if (receiver.userId == sender.userId) continue
                if (receiver.videoResolution.isBlank() || receiver.videoResolution == "0x0") {
                    val recLabel = receiver.userName.ifBlank { receiver.userId }
                    alerts.add("الكاميرا مفعلة لدى ($senderLabel) لكن دقة الفيديو المستلمة عند ($recLabel) = 0x0")
                }
            }
        }
    }

    return alerts.distinct()
}

private fun groupLogsIntoRooms(logs: List<ZegoDiagnosticEntry>): List<ZegoRoomMonitorGroup> {
    return logs
        .filter { it.roomId.isNotBlank() }
        .groupBy { it.roomId.trim() }
        .map { (roomId, roomLogs) ->
            val latestByUser = roomLogs
                .sortedByDescending { it.timestamp }
                .distinctBy { it.userId.trim().lowercase() }
            val roomType = latestByUser.firstOrNull { it.roomType.isNotBlank() }?.roomType ?: "unknown"
            val latestTs = latestByUser.maxOfOrNull { it.timestamp } ?: 0L
            ZegoRoomMonitorGroup(
                roomId = roomId,
                roomType = roomType,
                participants = latestByUser,
                anomalies = analyzeRoomAnomalies(latestByUser),
                latestTimestamp = latestTs
            )
        }
        .sortedByDescending { it.latestTimestamp }
}

private fun copyReportToClipboard(context: Context, label: String, text: String) {
    try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "تم نسخ التقرير الفني للحافظة بنجاح", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "تعذر النسخ للحافظة", Toast.LENGTH_SHORT).show()
    }
}

private fun formatFullDebugReport(
    bundle: ZegoDiagnosticsBundle,
    rooms: List<ZegoRoomMonitorGroup>
): String {
    val sb = StringBuilder()
    val s = bundle.summary
    sb.appendLine("=== AL-MAHALLA ZEGO AUDIO & VIDEO DEBUG REPORT ===")
    sb.appendLine("Generated At: ${formatTimestampArabic(System.currentTimeMillis())}")
    sb.appendLine(
        String.format(
            Locale.US,
            "Summary: ActiveRooms=%d | TotalLogs=%d | SuccessRate=%.1f%% | ErrorCount=%d | TopErrorCode=%d",
            s.activeRoomsCount, s.totalLogs, s.successRate, s.errorCount, s.topErrorCode
        )
    )
    sb.appendLine("====================================================")
    if (rooms.isEmpty()) {
        sb.appendLine("No Zego room telemetry logs recorded yet.")
    } else {
        rooms.forEachIndexed { idx, room ->
            sb.appendLine()
            sb.append(formatRoomDebugReport(room, idx + 1))
        }
    }
    return sb.toString()
}

private fun formatRoomDebugReport(room: ZegoRoomMonitorGroup, index: Int? = null): String {
    val sb = StringBuilder()
    val prefix = if (index != null) "[#$index] " else ""
    sb.appendLine("${prefix}RoomID: ${room.roomId} | Type: ${room.roomType} | Members: ${room.participants.size} | Updated: ${formatTimestampArabic(room.latestTimestamp)}")
    if (room.anomalies.isNotEmpty()) {
        sb.appendLine("Anomalies:")
        room.anomalies.forEach { a -> sb.appendLine("  - [ALERT] $a") }
    } else {
        sb.appendLine("Anomalies: NONE")
    }
    room.participants.forEach { m ->
        sb.appendLine("  * Member: ${m.userName} (userId=${m.userId})")
        sb.appendLine("    Device: ${m.deviceModel} | Android: ${m.androidVersion}")
        sb.appendLine("    Perms: ${m.permissionsStatus} | ZegoConfig: ${m.zegoConfigStatus}")
        sb.appendLine("    Login: ${m.loginResult} (errorCode=${m.loginErrorCode})")
        sb.appendLine("    Publish: ${m.publishStatus} (publishErrorCode=${m.publishErrorCode})")
        sb.appendLine("    Play: ${m.playStatus} | VideoRes=${m.videoResolution} (playErrorCode=${m.playErrorCode})")
        sb.appendLine("    AudioRoute: ${m.audioRoute}")
        sb.appendLine("    Timestamp: ${m.timestamp} (${formatTimestampArabic(m.timestamp)})")
    }
    return sb.toString()
}

@Composable
fun ZegoDiagnosticsMonitorTab(isDark: Boolean) {
    val context = LocalContext.current

    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    var bundle by remember { mutableStateOf(ZegoDiagnosticsBundle()) }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var autoRefreshEnabled by remember { mutableStateOf(true) }
    var selectedTypeFilter by remember { mutableStateOf("all") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Live Cloud Zego Credentials State
    var zegoConfig by remember { mutableStateOf<AdminZegoConfig?>(null) }
    var isConfigExpanded by remember { mutableStateOf(false) }
    var isSavingConfig by remember { mutableStateOf(false) }
    var editAppId by remember { mutableStateOf("") }
    var editAppSign by remember { mutableStateOf("") }
    var editServerSecret by remember { mutableStateOf("") }
    var editPreferToken by remember { mutableStateOf(false) }

    fun loadZegoConfig() {
        AdminApiClient.fetchAdminZegoConfig(context) { ok, cfg, _ ->
            if (ok && cfg != null) {
                zegoConfig = cfg
                if (editAppId.isBlank()) editAppId = cfg.appId.toString()
                if (editAppSign.isBlank()) editAppSign = cfg.appSign
                editPreferToken = cfg.preferToken
            }
        }
    }

    fun loadDiagnostics(showSpinner: Boolean = false) {
        if (showSpinner) isRefreshing = true
        AdminApiClient.fetchZegoDiagnostics(context, limit = 220) { ok, result, err ->
            isLoading = false
            isRefreshing = false
            if (ok && result != null) {
                bundle = result
                errorMessage = null
            } else if (!err.isNullOrBlank()) {
                errorMessage = err
            }
        }
    }

    LaunchedEffect(Unit) {
        loadZegoConfig()
        loadDiagnostics(showSpinner = true)
    }

    LaunchedEffect(autoRefreshEnabled) {
        while (autoRefreshEnabled) {
            delay(5_000L)
            loadDiagnostics(showSpinner = false)
        }
    }

    val allRoomGroups = remember(bundle.logs) { groupLogsIntoRooms(bundle.logs) }
    val filteredRooms = remember(allRoomGroups, selectedTypeFilter) {
        if (selectedTypeFilter == "all") allRoomGroups
        else allRoomGroups.filter { it.roomType.equals(selectedTypeFilter, ignoreCase = true) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Title & Action Controls Header
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = panel,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CommandCyan.copy(alpha = 0.16f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        tint = CommandCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "تشخيص الصوت والكاميرا (Zego Monitor)",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = if (autoRefreshEnabled) "تحديث حي تلقائي كل 5 ثوانٍ" else "التحديث التلقائي متوقف",
                                    fontSize = 11.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = if (autoRefreshEnabled) primaryAccent else textMuted
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = elevated,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { loadDiagnostics(showSpinner = true) }
                            ) {
                                Box(modifier = Modifier.padding(8.dp)) {
                                    if (isRefreshing) {
                                        CircularProgressIndicator(
                                            color = primaryAccent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "تحديث",
                                            tint = primaryAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = CommandRose.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, CommandRose.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        AdminApiClient.clearZegoDiagnostics(context) { ok, err ->
                                            if (ok) {
                                                bundle = ZegoDiagnosticsBundle()
                                                Toast.makeText(context, "تم مسح السجلات القديمة", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, err ?: "تعذر المسح", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                            ) {
                                Box(modifier = Modifier.padding(8.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = "مسح السجلات",
                                        tint = CommandRose,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Primary Copy Full Debug Report Button
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = primaryAccent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val report = formatFullDebugReport(bundle, allRoomGroups)
                                    copyReportToClipboard(context, "ZegoFullDebugReport", report)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    tint = primaryAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "نسخ التقرير الفني الكامل (Copy Debug Report)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = primaryAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (autoRefreshEnabled) CommandCyan.copy(alpha = 0.14f) else elevated,
                            border = BorderStroke(1.dp, if (autoRefreshEnabled) CommandCyan.copy(alpha = 0.4f) else border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { autoRefreshEnabled = !autoRefreshEnabled }
                        ) {
                            Text(
                                text = if (autoRefreshEnabled) "تلقائي: يعمل" else "تلقائي: متوقف",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = if (autoRefreshEnabled) CommandCyan else textMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }

        // Top Summary Metrics (Active Rooms, Success Rate, Error Count, Most Frequent ErrorCode)
        item {
            val s = bundle.summary
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZegoKpiCard(
                        title = "الغرف النشطة",
                        value = "${s.activeRoomsCount}",
                        subtitle = "${allRoomGroups.size} غرفة مسجلة",
                        accent = CommandCyan,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    ZegoKpiCard(
                        title = "نسبة نجاح الاتصال",
                        value = String.format(Locale.US, "%.1f%%", s.successRate),
                        subtitle = "${s.totalLogs} سجل فحص",
                        accent = primaryAccent,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZegoKpiCard(
                        title = "عدد الأخطاء",
                        value = "${s.errorCount}",
                        subtitle = if (s.errorCount == 0) "لا توجد أخطاء حالياً" else "تحتاج مراجعة فورية",
                        accent = if (s.errorCount > 0) CommandRose else primaryAccent,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    ZegoKpiCard(
                        title = "أكثر ErrorCode تكراراً",
                        value = if (s.topErrorCode == 0) "0 (سليم)" else "#${s.topErrorCode}",
                        subtitle = if (s.topErrorCode == 0) "بلا رموز أخطاء" else "رمز خطأ Zego المتكرر",
                        accent = if (s.topErrorCode == 0) CommandGold else CommandRose,
                        panel = panel,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Live Zego Credentials & Token04 Config Card
        item {
            val cfg = zegoConfig
            val has1001005 = bundle.summary.topErrorCode == 1001005 ||
                bundle.logs.any { it.loginErrorCode == 1001005 }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = panel,
                border = BorderStroke(1.dp, if (has1001005) CommandGold.copy(alpha = 0.6f) else border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { isConfigExpanded = !isConfigExpanded }
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VpnKey,
                                contentDescription = null,
                                tint = if (has1001005) CommandGold else primaryAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "إعدادات مفاتيح Zego السحابية (AppID / AppSign / Token)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = if (cfg != null) {
                                        "AppID: ${cfg.appId} | الوضع: ${cfg.authMode} | Secret: ${if (cfg.hasServerSecret) cfg.serverSecretMasked else "غير مضاف"}"
                                    } else {
                                        "جاري تحميل إعدادات Zego الحالية..."
                                    },
                                    fontSize = 10.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = if (isConfigExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = textMuted
                        )
                    }

                    if (isConfigExpanded || has1001005) {
                        HorizontalDivider(color = border, thickness = 0.8.dp)
                        if (has1001005) {
                            Text(
                                text = "سبب الخطأ 1001005: عدم تطابق AppID / AppSign مع لوحة ZEGOCLOUD أو تفعيل Token Auth بالمشروع. يمكنك تحديث المفاتيح أو إضافة ServerSecret (32 حرف) هنا مباشرة دون إعادة بناء التطبيق.",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = CommandGold
                            )
                        }

                        OutlinedTextField(
                            value = editAppId,
                            onValueChange = { editAppId = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Zego AppID", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary,
                                focusedBorderColor = primaryAccent,
                                unfocusedBorderColor = border
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = editAppSign,
                            onValueChange = { editAppSign = it.trim() },
                            label = { Text("Zego AppSign (64 Hex)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary,
                                focusedBorderColor = primaryAccent,
                                unfocusedBorderColor = border
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = editServerSecret,
                            onValueChange = { editServerSecret = it.trim() },
                            label = {
                                Text(
                                    if (cfg?.hasServerSecret == true) "ServerSecret جديد (اختياري - الحالي محفوظ ${cfg.serverSecretMasked})" else "Zego ServerSecret (32 char لتوليد Token04)",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 11.sp
                                )
                            },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary,
                                focusedBorderColor = CommandCyan,
                                unfocusedBorderColor = border
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "تفضيل مصادقة Token04 تلقائياً",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Switch(
                                checked = editPreferToken,
                                onCheckedChange = { editPreferToken = it }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !isSavingConfig,
                                onClick = {
                                    val parsedId = editAppId.trim().toLongOrNull()
                                    if (parsedId == null || parsedId <= 0L) {
                                        Toast.makeText(context, "يرجى إدخال AppID صحيح", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    isSavingConfig = true
                                    AdminApiClient.updateAdminZegoConfig(
                                        context = context,
                                        appId = parsedId,
                                        appSign = editAppSign.trim(),
                                        serverSecret = editServerSecret.trim().takeIf { it.isNotEmpty() },
                                        preferToken = editPreferToken
                                    ) { ok, updated, err ->
                                        isSavingConfig = false
                                        if (ok && updated != null) {
                                            zegoConfig = updated
                                            editAppId = updated.appId.toString()
                                            editAppSign = updated.appSign
                                            editServerSecret = ""
                                            editPreferToken = updated.preferToken
                                            Toast.makeText(context, "تم حفظ مفاتيح Zego وتفعيلها فوراً", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, err ?: "فشل حفظ إعدادات Zego", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = primaryAccent),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isSavingConfig) "جاري الحفظ..." else "حفظ وتفعيل فوري",
                                    fontFamily = TajawalFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                enabled = !isSavingConfig,
                                onClick = {
                                    isSavingConfig = true
                                    AdminApiClient.updateAdminZegoConfig(
                                        context = context,
                                        reset = true
                                    ) { ok, updated, err ->
                                        isSavingConfig = false
                                        if (ok && updated != null) {
                                            zegoConfig = updated
                                            editAppId = updated.appId.toString()
                                            editAppSign = updated.appSign
                                            editServerSecret = ""
                                            editPreferToken = updated.preferToken
                                            Toast.makeText(context, "تمت إعادة تعيين مفاتيح Zego للافتراضي", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, err ?: "تعذر إعادة التعيين", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("افتراضي", fontFamily = TajawalFontFamily, fontSize = 11.sp, color = textMuted)
                            }
                        }
                    }
                }
            }
        }

        // Room Type Filter Row
        item {
            val filters = listOf(
                "all" to "الكل (${allRoomGroups.size})",
                "youtube" to "يوتيوب",
                "movies" to "أفلام",
                "tv" to "قنوات TV",
                "m3u" to "M3U",
                "call" to "مكالمات"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                filters.forEach { (key, label) ->
                    val selected = selectedTypeFilter == key
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) primaryAccent.copy(alpha = 0.18f) else panel,
                        border = BorderStroke(1.dp, if (selected) primaryAccent else border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedTypeFilter = key }
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                            fontFamily = TajawalFontFamily,
                            color = if (selected) primaryAccent else textMuted,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CommandRose.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, CommandRose.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = CommandRose,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (isLoading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = primaryAccent)
                }
            }
        } else if (filteredRooms.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MeetingRoom,
                            contentDescription = null,
                            tint = textMuted,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "لا توجد تقارير تشخيص صوت/فيديو مسجلة حالياً",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "بمجرد دخول أي مستخدم إلى غرفة أو مكالمة، ستظهر حالته التقنية هنا فوراً",
                            fontSize = 11.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
            }
        } else {
            items(filteredRooms, key = { it.roomId }) { room ->
                ZegoRoomMonitorCard(
                    room = room,
                    panel = panel,
                    elevated = elevated,
                    border = border,
                    textPrimary = textPrimary,
                    textMuted = textMuted,
                    primaryAccent = primaryAccent,
                    onCopyRoomReport = {
                        copyReportToClipboard(context, "ZegoRoom_${room.roomId}", formatRoomDebugReport(room))
                    }
                )
            }
        }
    }
}

@Composable
private fun ZegoKpiCard(
    title: String,
    value: String,
    subtitle: String,
    accent: Color,
    panel: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = panel,
        border = BorderStroke(1.dp, border),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                fontFamily = TajawalFontFamily,
                color = textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                fontFamily = TajawalFontFamily,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                fontFamily = TajawalFontFamily,
                color = textPrimary.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ZegoRoomMonitorCard(
    room: ZegoRoomMonitorGroup,
    panel: Color,
    elevated: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    primaryAccent: Color,
    onCopyRoomReport: () -> Unit
) {
    val hasAnomalies = room.anomalies.isNotEmpty()
    val cardBorder = if (hasAnomalies) CommandRose.copy(alpha = 0.55f) else border

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = panel,
        border = BorderStroke(1.2.dp, cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Room Header + Per-Room Copy Debug Report Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = CommandViolet.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = room.roomType.uppercase(Locale.US),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = CommandViolet,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = room.roomId,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "${room.participants.size} مشارك • آخر تحديث: ${formatTimestampArabic(room.latestTimestamp)}",
                        fontSize = 10.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = elevated,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCopyRoomReport)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "نسخ تقرير الغرفة",
                            tint = CommandCyan,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "نسخ التقرير",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                }
            }

            // Red Anomaly Alert Banner(s)
            if (hasAnomalies) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CommandRose.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CommandRose.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = CommandRose,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "تنبيهات وخلل مكتشف في هذه الغرفة (${room.anomalies.size})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = TajawalFontFamily,
                                color = CommandRose
                            )
                        }
                        room.anomalies.forEach { anomaly ->
                            Text(
                                text = "• $anomaly",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = CommandRose
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = border, thickness = 0.8.dp)

            // Participant Diagnostic Rows
            room.participants.forEach { member ->
                val hasMemberError = member.loginErrorCode != 0 ||
                    member.publishErrorCode != 0 ||
                    member.playErrorCode != 0 ||
                    member.zegoConfigStatus.equals("MISSING", ignoreCase = true) ||
                    member.permissionsStatus.contains("DENIED", ignoreCase = true)
                val isConnected = member.loginErrorCode == 0 &&
                    (member.loginResult.contains("LOGINED", ignoreCase = true) ||
                        member.loginResult.contains("RECONNECTED", ignoreCase = true))
                val publishingNow = isEntryPublishing(member)
                val playingNow = member.playStatus.contains("PLAYING", ignoreCase = true)

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = elevated,
                    border = BorderStroke(
                        1.dp,
                        if (hasMemberError) CommandRose.copy(alpha = 0.5f) else border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (hasMemberError) Icons.Default.Error else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (hasMemberError) CommandRose else if (isConnected) primaryAccent else CommandGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column {
                                    Text(
                                        text = member.userName.ifBlank { member.userId },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = TajawalFontFamily,
                                        color = textPrimary
                                    )
                                    Text(
                                        text = "ID: ${member.userId}",
                                        fontSize = 10.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textMuted
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = (if (isConnected) primaryAccent else if (member.loginErrorCode != 0) CommandRose else CommandGold)
                                    .copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = when {
                                        member.loginErrorCode != 0 -> "فشل (#${member.loginErrorCode})"
                                        isConnected -> "متصل (0)"
                                        else -> member.loginResult.ifBlank { "قيد الاتصال" }
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isConnected) primaryAccent else if (member.loginErrorCode != 0) CommandRose else CommandGold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                tint = textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${member.deviceModel.ifBlank { "جهاز غير معروف" }} • Android ${member.androidVersion} • ZegoConfig: ${member.zegoConfigStatus}",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = "الأذونات: ${member.permissionsStatus.ifBlank { "غير محدد" }}",
                            fontSize = 10.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (member.permissionsStatus.contains("DENIED", ignoreCase = true)) CommandRose else primaryAccent
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = if (publishingNow) primaryAccent else textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "الإرسال (Publish): ${member.publishStatus}",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (member.publishErrorCode != 0) CommandRose else textPrimary.copy(alpha = 0.88f)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = null,
                                tint = if (playingNow) CommandCyan else textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "الاستقبال (Play): ${member.playStatus} | الدقة: ${member.videoResolution}",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = if (member.playErrorCode != 0) CommandRose else textPrimary.copy(alpha = 0.88f)
                            )
                        }

                        Text(
                            text = "مسار الصوت (AudioRoute): ${member.audioRoute}",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = if (member.audioRoute.contains("MODE_NORMAL", ignoreCase = true) && (publishingNow || playingNow)) CommandGold else textMuted
                        )
                    }
                }
            }
        }
    }
}
