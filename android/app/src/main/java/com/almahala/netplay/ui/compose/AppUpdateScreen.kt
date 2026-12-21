package com.almahala.netplay.ui.compose

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.almahala.netplay.network.AppInfoHelper
import com.almahala.netplay.network.AppUpdateManager
import java.io.File

private fun formatApkSize(bytes: Long): String {
    if (bytes <= 0L) return "غير محدد"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format("%.1f MB", mb)
}

@Composable
fun AppUpdateScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val installedVersionName = remember { AppInfoHelper.getVersionName(context) }
    val installedVersionCode = remember { AppInfoHelper.getVersionCode(context) }

    val latestUpdate by AppUpdateManager.latestUpdateState
    val hasUpdate by AppUpdateManager.hasUpdateAvailableState
    val isChecking by AppUpdateManager.isCheckingState

    var isDownloading by remember { mutableStateOf(false) }
    var downloadPercent by remember { mutableIntStateOf(0) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var totalBytes by remember { mutableLongStateOf(0L) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var waitingUnknownSourcesPermission by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        AppUpdateManager.checkForUpdate(context, force = true) { info, _, err ->
            errorMessage = if (err != null && info == null) err else null
            if (info != null) {
                val cachedFile = AppUpdateManager.getDownloadedApkIfValid(context, info)
                downloadedApkFile = cachedFile
                if (cachedFile != null) {
                    downloadPercent = 100
                    downloadedBytes = cachedFile.length()
                    totalBytes = cachedFile.length()
                }
            } else {
                downloadedApkFile = null
            }
        }
    }

    LaunchedEffect(latestUpdate) {
        val info = latestUpdate
        if (info != null) {
            val cachedFile = AppUpdateManager.getDownloadedApkIfValid(context, info)
            downloadedApkFile = cachedFile
            if (cachedFile != null) {
                downloadPercent = 100
                downloadedBytes = cachedFile.length()
                totalBytes = cachedFile.length()
            }
        } else {
            downloadedApkFile = null
        }
    }

    DisposableEffect(lifecycleOwner, downloadedApkFile, waitingUnknownSourcesPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && waitingUnknownSourcesPermission) {
                waitingUnknownSourcesPermission = false
                val file = downloadedApkFile
                if (file != null && AppUpdateManager.canInstallPackages(context)) {
                    AppUpdateManager.installApk(context, file)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun triggerInstall(apkFile: File) {
        if (!AppUpdateManager.canInstallPackages(context)) {
            waitingUnknownSourcesPermission = true
            Toast.makeText(
                context,
                "يرجى السماح بتثبيت التطبيقات من هذا المصدر ثم العودة لإكمال التثبيت",
                Toast.LENGTH_LONG
            ).show()
            AppUpdateManager.openUnknownSourcesSettings(context)
            return
        }
        val launched = AppUpdateManager.installApk(context, apkFile)
        if (!launched) {
            Toast.makeText(context, "تعذر فتح شاشة تثبيت التحديث", Toast.LENGTH_SHORT).show()
        }
    }

    fun startDownloadAndInstall() {
        val target = latestUpdate ?: return
        val cached = AppUpdateManager.getDownloadedApkIfValid(context, target)
        if (cached != null) {
            downloadedApkFile = cached
            downloadPercent = 100
            triggerInstall(cached)
            return
        }
        errorMessage = null
        isDownloading = true
        downloadPercent = 0
        downloadedBytes = 0L
        totalBytes = target.fileSize
        AppUpdateManager.downloadUpdateApk(
            context = context,
            update = target,
            onProgress = { pct, dl, tot ->
                downloadPercent = pct
                downloadedBytes = dl
                totalBytes = tot
            },
            onComplete = { ok, file, err ->
                isDownloading = false
                if (ok && file != null) {
                    downloadedApkFile = file
                    downloadPercent = 100
                    triggerInstall(file)
                } else {
                    errorMessage = err ?: "تعذر تنزيل ملف التحديث"
                    Toast.makeText(context, errorMessage, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    val updateTokens = appTokens()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تحديث التطبيق",
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = updateTokens.textPrimary
                        )

                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(42.dp)
                            .background(Color.White, CircleShape)
                            .border(1.dp, Color(0xFFE2E8F0), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color(0xFF0F172A),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Hero Status Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = if (hasUpdate) {
                                            listOf(Color(0xFF2563EB), Color(0xFF1D4ED8))
                                        } else {
                                            listOf(Color(0xFF10B981), Color(0xFF059669))
                                        }
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (hasUpdate) Icons.Default.SystemUpdate else Icons.Default.Verified,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(38.dp)
                            )
                        }

                        Text(
                            text = when {
                                isChecking -> "جاري التحقق من التحديثات..."
                                hasUpdate && latestUpdate != null -> "يتوفر إصدار جديد (v${latestUpdate!!.versionName})"
                                latestUpdate != null -> "تطبيقك محدّث إلى آخر إصدار"
                                else -> "تحديث التطبيق"
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A),
                            textAlign = TextAlign.Center
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFF1F5F9)
                        ) {
                            Text(
                                text = "الإصدار المثبّت حالياً: v$installedVersionName (رقم البناء $installedVersionCode)",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF475569),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Latest Release Card
                latestUpdate?.let { info ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFDBEAFE))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "أحدث نسخة من الإدارة",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF0F172A)
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (hasUpdate) Color(0xFFEFF6FF) else Color(0xFFECFDF5)
                                ) {
                                    Text(
                                        text = "v${info.versionName} • ${formatApkSize(info.fileSize)}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = TajawalFontFamily,
                                        color = if (hasUpdate) Color(0xFF2563EB) else Color(0xFF059669),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Divider(color = Color(0xFFF1F5F9))

                            Text(
                                text = "ما الجديد في هذا التحديث:",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF334155)
                            )
                            Text(
                                text = info.releaseNotes.ifBlank { "تحسينات عامة في الأداء والاستقرار وحل الأخطاء." },
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF475569)
                            )
                        }
                    }
                }

                // Download Progress Card
                if (isDownloading || downloadedApkFile != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFF8FAFC)),
                        border = BorderStroke(1.dp, Color(0xFFBFDBFE))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isDownloading) "جاري تنزيل ملف التحديث..." else "اكتمل التنزيل وجاهز للتثبيت ✅",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (isDownloading) Color(0xFF1E3A8A) else Color(0xFF059669)
                                )
                                Text(
                                    text = "$downloadPercent%",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF2563EB)
                                )
                            }

                            LinearProgressIndicator(
                                progress = { (downloadPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (isDownloading) Color(0xFF2563EB) else Color(0xFF10B981),
                                trackColor = Color(0xFFE2E8F0)
                            )

                            if (totalBytes > 0L || downloadedBytes > 0L) {
                                Text(
                                    text = "${formatApkSize(downloadedBytes)} / ${formatApkSize(totalBytes)}",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = Color(0xFF64748B)
                                )
                            }
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFFEF2F2),
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage!!,
                            fontSize = 12.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFFDC2626),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Primary Update / Install Action
                if (latestUpdate != null) {
                    val readyFile = downloadedApkFile
                    Button(
                        onClick = {
                            if (!isDownloading) {
                                if (readyFile != null && readyFile.exists()) {
                                    triggerInstall(readyFile)
                                } else {
                                    startDownloadAndInstall()
                                }
                            }
                        },
                        enabled = !isDownloading,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when {
                                readyFile != null -> Color(0xFF059669)
                                hasUpdate -> Color(0xFF2563EB)
                                else -> Color(0xFF0F172A)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "جاري التنزيل ($downloadPercent%)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                        } else if (readyFile != null) {
                            Icon(Icons.Default.InstallMobile, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "تثبيت التحديث الآن",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (hasUpdate) {
                                    "تنزيل وتثبيت التحديث (v${latestUpdate!!.versionName})"
                                } else {
                                    "تنزيل وتثبيت النسخة المنشورة (v${latestUpdate!!.versionName})"
                                },
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = Color.White
                            )
                        }
                    }
                }

                // Check Again Button
                OutlinedButton(
                    onClick = {
                        errorMessage = null
                        AppUpdateManager.checkForUpdate(context, force = true) { info, hasNew, err ->
                            if (err != null && info == null) {
                                errorMessage = err
                            } else if (!hasNew) {
                                Toast.makeText(context, "أنت تستخدم أحدث إصدار متاح", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isChecking && !isDownloading,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = "التحقق من وجود تحديثات",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = TajawalFontFamily,
                        color = updateTokens.textPrimary
                    )
                }
            }
        }
        }
    }
}
