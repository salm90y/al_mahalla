package com.almahala.netplay.ui.compose

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.ZegoCallManager
import com.almahala.netplay.network.ZegoTelemetryReporter

@Composable
fun ZegoLiveDiagnosticsCard(
    context: Context,
    roomId: String,
    roomType: String,
    isDark: Boolean
) {
    val engineCreated = ZegoCallManager.engineCreatedState
    val appIdPrefix = ZegoCallManager.appIdPrefixState
    val appSignStatus = ZegoCallManager.appSignStatusState
    val zegoAuthMode = ZegoCallManager.zegoAuthModeState
    val activeRoomId = ZegoCallManager.activeRoomIdState.ifBlank { roomId.trim() }
    val roomState = ZegoCallManager.roomStateTextState
    val loginErrorCode = ZegoCallManager.loginErrorCodeState
    val localStreamId = ZegoCallManager.localStreamIdState.ifBlank { "none" }
    val publishState = ZegoCallManager.publishStateTextState
    val micMuted = ZegoCallManager.micMutedState
    val publishErrorCode = ZegoCallManager.publishErrorCodeState
    val remoteStreams = ZegoCallManager.remoteStreamsSummaryState
    val playerState = ZegoCallManager.playerStateTextState
    val playErrorCode = ZegoCallManager.playErrorCodeState
    val note = ZegoCallManager.lastDiagnosticNoteState
    val uploadStatus = ZegoTelemetryReporter.lastUploadStatusState

    val micPermGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    val micPermText = if (micPermGranted) "GRANTED" else "DENIED"

    val hasAnyError = !engineCreated ||
        appIdPrefix == "EMPTY" ||
        appSignStatus == "EMPTY" ||
        loginErrorCode != 0 ||
        publishErrorCode != 0 ||
        playErrorCode != 0 ||
        !micPermGranted ||
        uploadStatus.startsWith("FAILED")

    val cardBg = if (isDark) DarkSurface else Color.White
    val cardBorder = if (hasAnyError) Color(0xFFEF4444).copy(alpha = 0.55f) else if (isDark) DarkBorder else Color(0xFFE2EAFD)
    val rowBg = if (isDark) DarkBg else Color(0xFFF8FAFC)
    val titleColor = if (isDark) DarkTextPrimary else Color(0xFF0F172A)
    val subColor = if (isDark) DarkTextSecondary else Color(0xFF475569)
    val uploadColor = when {
        uploadStatus.startsWith("SUCCESS") -> Color(0xFF10B981)
        uploadStatus.startsWith("FAILED") || uploadStatus.startsWith("SKIPPED") -> Color(0xFFEF4444)
        else -> Color(0xFF2563EB)
    }

    val fullReportText = buildString {
        appendLine("=== Zego Live Diagnostic Report ===")
        appendLine("RoomType: $roomType")
        appendLine("1) حالة المحرك والمفاتيح: EngineCreated=$engineCreated | AppID=$appIdPrefix | Auth=$appSignStatus ($zegoAuthMode)")
        appendLine("2) حالة الغرفة: RoomID=$activeRoomId | RoomState=$roomState | LoginErrorCode=$loginErrorCode")
        appendLine("3) حالة الإرسال (Publish): LocalStreamID=$localStreamId | PublishState=$publishState | MicPermission=$micPermText | MicMuted=$micMuted | PublishErrorCode=$publishErrorCode")
        appendLine("4) حالة الاستقبال (Play): RemoteStreams=$remoteStreams | PlayerState=$playerState | PlayErrorCode=$playErrorCode")
        appendLine("5) حالة إرسال التقرير للأدمن: $uploadStatus")
        if (note.isNotBlank()) {
            appendLine("Note: $note")
        }
    }.trim()

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.BugReport,
                        contentDescription = null,
                        tint = if (hasAnyError) Color(0xFFEF4444) else Color(0xFF2563EB),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "تشخيص البث الصوتي المباشر (Agora RTC)",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = titleColor
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = (if (engineCreated && micPermGranted) Color(0xFF10B981) else Color(0xFFEF4444)).copy(alpha = 0.14f)
                ) {
                    Text(
                        text = if (engineCreated) "Engine OK" else "Engine OFF",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (engineCreated) Color(0xFF10B981) else Color(0xFFEF4444),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                DiagItemRow(
                    label = "1. حالة المحرك والمفاتيح:",
                    value = "EngineCreated=$engineCreated | AppID=$appIdPrefix | Auth=$appSignStatus ($zegoAuthMode)",
                    titleColor = titleColor,
                    valueColor = if (!engineCreated || appIdPrefix == "EMPTY" || appSignStatus == "EMPTY") Color(0xFFEF4444) else subColor
                )
                DiagItemRow(
                    label = "2. حالة الغرفة:",
                    value = "RoomID=$activeRoomId | RoomState=$roomState | LoginErrorCode=$loginErrorCode",
                    titleColor = titleColor,
                    valueColor = if (loginErrorCode != 0) Color(0xFFEF4444) else subColor
                )
                DiagItemRow(
                    label = "3. حالة الإرسال (Publish):",
                    value = "LocalStreamID=$localStreamId | PublishState=$publishState | MicPermission=$micPermText | MicMuted=$micMuted | PublishErrorCode=$publishErrorCode",
                    titleColor = titleColor,
                    valueColor = if (publishErrorCode != 0 || !micPermGranted) Color(0xFFEF4444) else subColor
                )
                DiagItemRow(
                    label = "4. حالة الاستقبال (Play):",
                    value = "RemoteStreams=$remoteStreams | PlayerState=$playerState | PlayErrorCode=$playErrorCode",
                    titleColor = titleColor,
                    valueColor = if (playErrorCode != 0) Color(0xFFEF4444) else subColor
                )
                DiagItemRow(
                    label = "5. حالة إرسال التقرير للأدمن:",
                    value = uploadStatus,
                    titleColor = titleColor,
                    valueColor = uploadColor
                )
                if (note.isNotBlank()) {
                    DiagItemRow(
                        label = "آخر حدث:",
                        value = note,
                        titleColor = titleColor,
                        valueColor = subColor
                    )
                }
            }

            if (loginErrorCode == 101 || loginErrorCode == 109 || loginErrorCode == 110 || loginErrorCode == 17) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFEF4444).copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when (loginErrorCode) {
                            109, 110 -> "تنبيه Agora ($loginErrorCode): التوكن مفقود أو غير صالح — تأكد من حفظ App Certificate (32 حرف) من console.agora.io في إعدادات البث بتطبيق الإدارة."
                            101 -> "تنبيه Agora (101): App ID غير صالح — تحقق من Agora App ID في إعدادات البث بتطبيق الإدارة."
                            else -> "تنبيه Agora ($loginErrorCode): تعذر الانضمام للقناة الصوتية، يتم تحديث التوكن وإعادة المحاولة."
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFFEF4444),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        try {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cb?.setPrimaryClip(ClipData.newPlainText("zego_diag_report", fullReportText))
                            Toast.makeText(context, "تم نسخ تقرير الفحص بنجاح 📋", Toast.LENGTH_SHORT).show()
                        } catch (_: Throwable) {
                            Toast.makeText(context, "تعذر نسخ التقرير", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "نسخ تقرير الفحص",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily
                    )
                }

                OutlinedButton(
                    onClick = {
                        ZegoCallManager.reportRoomEventTelemetry(
                            context = context.applicationContext,
                            roomId = activeRoomId.ifBlank { roomId.trim() },
                            userId = CloudflareClient.getCurrentUserId(context),
                            userName = CloudflareClient.getCurrentUsername(context),
                            roomType = roomType,
                            eventTag = "MANUAL_DIAG_TEST",
                            forceImmediate = true
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF2563EB).copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "فحص السيرفر",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF2563EB)
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagItemRow(
    label: String,
    value: String,
    titleColor: Color,
    valueColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = TajawalFontFamily,
            color = titleColor
        )
        Text(
            text = value,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            color = valueColor,
            lineHeight = 13.sp
        )
    }
}
