package com.almahala.admin.ui.compose

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.almahala.admin.model.AdminEmulatorItem
import com.almahala.admin.model.AdminPs1EmulatorConfig
import com.almahala.admin.model.AdminPs1GameItem
import com.almahala.admin.model.AdminR2StorageStats
import com.almahala.admin.model.formatByteSize
import com.almahala.admin.model.formatTimestampArabic
import com.almahala.admin.network.AdminApiClient
import com.almahala.admin.service.AdminUploadForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun AdminPs1GamesTab(
    isDark: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    val categories = remember { listOf("كلاسيك", "أكشن", "قتال", "رياضة", "مغامرات", "سباق") }

    var games by remember { mutableStateOf<List<AdminPs1GameItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var gamesError by remember { mutableStateOf("") }
    var lastPublishedMessage by remember { mutableStateOf("") }

    var titleInput by remember { mutableStateOf("") }
    var descInput by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("كلاسيك") }
    var selectedPlatform by remember { mutableStateOf("ps1") }

    var emulators by remember { mutableStateOf<List<AdminEmulatorItem>>(emptyList()) }
    var isEmulatorsLoading by remember { mutableStateOf(false) }
    var uploadingEmuId by remember { mutableStateOf<String?>(null) }
    var uploadingEmuIsCore by remember { mutableStateOf(true) }
    var uploadingEmuPct by remember { mutableStateOf(0) }
    var newEmuId by remember { mutableStateOf("") }
    var newEmuName by remember { mutableStateOf("") }
    var newEmuShort by remember { mutableStateOf("") }
    var newEmuCoreFile by remember { mutableStateOf("") }
    var newEmuCoreUrl by remember { mutableStateOf("") }
    var newEmuExtensions by remember { mutableStateOf("") }
    var newEmuNeedsBios by remember { mutableStateOf(false) }
    var isSavingEmu by remember { mutableStateOf(false) }
    var isBulkSyncing by remember { mutableStateOf(false) }
    var bulkSyncPct by remember { mutableStateOf(0) }
    var bulkSyncLabel by remember { mutableStateOf("") }
    val bundledBiosMap = remember { AdminApiClient.loadBundledBiosStatus(context) }

    val adminScope = rememberCoroutineScope()
    var autoSuggestedTitle by remember { mutableStateOf("") }
    var userPickedCoverManually by remember { mutableStateOf(false) }

    var selectedCoverUri by remember { mutableStateOf<Uri?>(null) }
    var selectedCoverName by remember { mutableStateOf("") }
    var coverUrlInput by remember { mutableStateOf("") }

    var selectedRomUri by remember { mutableStateOf<Uri?>(null) }
    var selectedRomName by remember { mutableStateOf("") }
    var selectedRomSize by remember { mutableStateOf(0L) }
    var romUrlInput by remember { mutableStateOf("") }

    val fgUpload by AdminUploadForegroundService.uploadState.collectAsState()
    val isPublishing = fgUpload.isUploading
    val progressPct = fgUpload.progressPercent
    val progressSent = fgUpload.sentBytes
    val progressTotal = fgUpload.totalBytes
    val progressStage = fgUpload.stageLabel

    var r2Stats by remember { mutableStateOf<AdminR2StorageStats?>(null) }
    var isR2Loading by remember { mutableStateOf(false) }
    var r2Error by remember { mutableStateOf("") }

    var deletingGame by remember { mutableStateOf<AdminPs1GameItem?>(null) }
    var selectedStoreFilterPlatform by remember { mutableStateOf("all") }

    // Batch Multi-Game Upload (ZIP Pack / Folder / Multiple Files)
    var isScanningBatch by remember { mutableStateOf(false) }
    var batchQueue by remember { mutableStateOf<List<AdminApiClient.BatchDetectedGame>>(emptyList()) }
    var isBatchDialogOpen by remember { mutableStateOf(false) }
    val isBatchUploading = fgUpload.isUploading && fgUpload.isBatch
    val batchUploadedCount = fgUpload.queueCompleted
    val batchTotalCount = fgUpload.queueTotal
    val batchCurrentTitle = fgUpload.currentTitle
    val batchCurrentPct = fgUpload.progressPercent

    // 0 = Games Catalog, 1 = Emulator & BIOS Settings, 2 = Multi-Emulators Manager
    var activeSubTab by remember { mutableStateOf(0) }
    var emuConfig by remember { mutableStateOf(AdminPs1EmulatorConfig()) }
    var isConfigLoading by remember { mutableStateOf(false) }
    var isConfigSaving by remember { mutableStateOf(false) }
    var isUploadingBios by remember { mutableStateOf(false) }
    var isUploadingCore by remember { mutableStateOf(false) }
    var coreUploadPct by remember { mutableStateOf(0) }

    var biosUrlInput by remember { mutableStateOf("") }
    var coreUrlInput by remember { mutableStateOf("") }
    var autoSyncBios by remember { mutableStateOf(true) }
    var audioEnabled by remember { mutableStateOf(true) }
    var defaultVolume by remember { mutableStateOf(1.0f) }
    var frameSkip by remember { mutableStateOf(0) }
    var hapticsDefault by remember { mutableStateOf(true) }

    fun applyConfigToState(cfg: AdminPs1EmulatorConfig) {
        emuConfig = cfg
        biosUrlInput = cfg.biosUrl
        coreUrlInput = cfg.coreUrl
        autoSyncBios = cfg.autoSyncBios
        audioEnabled = cfg.audioEnabled
        defaultVolume = cfg.defaultVolume.coerceIn(0f, 1f)
        frameSkip = cfg.frameSkip.coerceIn(0, 4)
        hapticsDefault = cfg.hapticsDefault
    }

    fun reloadConfig() {
        isConfigLoading = true
        AdminApiClient.fetchPs1Config(context) { ok, cfg, err ->
            isConfigLoading = false
            if (ok && cfg != null) {
                applyConfigToState(cfg)
            } else if (!err.isNullOrBlank()) {
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun reloadEmulators() {
        isEmulatorsLoading = true
        AdminApiClient.fetchEmulators(context) { ok, list, err ->
            isEmulatorsLoading = false
            if (ok) emulators = list
            else if (!err.isNullOrBlank()) Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        }
    }

    fun reloadR2Storage(forceRefresh: Boolean = false) {
        isR2Loading = true
        r2Error = ""
        AdminApiClient.fetchR2StorageStats(context, forceRefresh = forceRefresh) { ok, stats, err ->
            isR2Loading = false
            if (ok && stats != null) {
                r2Stats = stats
                r2Error = ""
            } else {
                r2Error = err ?: "تعذر قراءة مساحة Cloudflare R2"
            }
        }
    }

    fun reloadGames() {
        isLoading = true
        gamesError = ""
        AdminApiClient.fetchPs1Games(context) { ok, list, err ->
            isLoading = false
            if (ok) {
                games = list
                gamesError = ""
            } else {
                gamesError = err ?: "تعذر جلب الألعاب المنشورة"
                if (!err.isNullOrBlank()) {
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Upload continues regardless of notification grant */ }

    fun ensureNotificationPermissionForUploads() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    LaunchedEffect(fgUpload.eventSeq) {
        if (fgUpload.eventSeq <= 0L) return@LaunchedEffect
        val saved = fgUpload.lastSavedGame
        if (saved != null) {
            games = listOf(saved) + games.filterNot { it.id == saved.id }
        }
        if (!fgUpload.isUploading && fgUpload.lastFinishedSuccess != null) {
            val msg = fgUpload.lastFinishedMessage
            if (fgUpload.lastFinishedSuccess == true) {
                if (msg.isNotBlank()) lastPublishedMessage = msg
                if (!fgUpload.isBatch) {
                    titleInput = ""
                    autoSuggestedTitle = ""
                    descInput = ""
                    selectedCoverUri = null
                    selectedCoverName = ""
                    userPickedCoverManually = false
                    coverUrlInput = ""
                    selectedRomUri = null
                    selectedRomName = ""
                    selectedRomSize = 0L
                    romUrlInput = ""
                }
            }
            if (msg.isNotBlank()) {
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            reloadGames()
            reloadR2Storage(forceRefresh = true)
            AdminUploadForegroundService.clearLastFinishedNotice()
        }
    }

    val emuAssetPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val targetId = uploadingEmuId
        if (uri != null && !targetId.isNullOrBlank()) {
            uploadingEmuPct = 0
            AdminApiClient.uploadEmulatorAsset(
                context = context,
                emulatorId = targetId,
                isCore = uploadingEmuIsCore,
                fileUri = uri,
                onProgress = { uploadingEmuPct = it },
                callback = { ok, _, err ->
                    uploadingEmuId = null
                    if (ok) {
                        Toast.makeText(context, if (uploadingEmuIsCore) "تم رفع المحرك بنجاح" else "تم رفع ملف BIOS بنجاح", Toast.LENGTH_LONG).show()
                        reloadEmulators()
                    } else {
                        Toast.makeText(context, err ?: "فشل رفع الملف", Toast.LENGTH_LONG).show()
                    }
                }
            )
        } else {
            uploadingEmuId = null
        }
    }

    LaunchedEffect(Unit) {
        reloadGames()
        reloadConfig()
        reloadEmulators()
        reloadR2Storage(forceRefresh = false)
    }

    val biosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingBios = true
            AdminApiClient.uploadPs1Bios(context, uri) { ok, cfg, err ->
                isUploadingBios = false
                if (ok && cfg != null) {
                    applyConfigToState(cfg)
                    Toast.makeText(context, "تم رفع ملف BIOS بنجاح وسيتزامن تلقائياً لجميع المستخدمين", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, err ?: "فشل رفع ملف BIOS", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val corePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingCore = true
            coreUploadPct = 0
            AdminApiClient.uploadPs1Core(
                context = context,
                coreUri = uri,
                onProgress = { coreUploadPct = it },
                callback = { ok, cfg, err ->
                    isUploadingCore = false
                    if (ok && cfg != null) {
                        applyConfigToState(cfg)
                        Toast.makeText(context, "تم رفع محرك PS1 بنجاح", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, err ?: "فشل رفع محرك PS1", Toast.LENGTH_LONG).show()
                    }
                }
            )
        }
    }

    val coverPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            userPickedCoverManually = true
            selectedCoverUri = uri
            val (name, _) = AdminApiClient.inspectPickedFileNameAndSize(context, uri)
            selectedCoverName = name
            coverUrlInput = ""
        }
    }

    val romPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedRomUri = uri
            val (name, size) = AdminApiClient.inspectPickedFileNameAndSize(context, uri)
            selectedRomName = name
            selectedRomSize = size
            romUrlInput = ""

            val quickTitle = AdminApiClient.cleanGameTitleFromFilename(name)
            if (titleInput.isBlank() || titleInput == autoSuggestedTitle) {
                titleInput = quickTitle
                autoSuggestedTitle = quickTitle
            }
            adminScope.launch {
                val meta = withContext(Dispatchers.IO) {
                    AdminApiClient.extractGameMetadataAndCoverFromRom(context, uri, name)
                }
                if (meta.suggestedTitle.isNotBlank() && (titleInput.isBlank() || titleInput == autoSuggestedTitle)) {
                    titleInput = meta.suggestedTitle
                    autoSuggestedTitle = meta.suggestedTitle
                }
                if (!userPickedCoverManually && meta.coverUri != null) {
                    selectedCoverUri = meta.coverUri
                    selectedCoverName = "تلقائي: ${meta.coverFileName}"
                    coverUrlInput = ""
                }
            }
        }
    }

    val batchZipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isScanningBatch = true
            adminScope.launch {
                val found = withContext(Dispatchers.IO) {
                    AdminApiClient.extractBatchGamesFromZip(context, uri, selectedPlatform)
                }
                isScanningBatch = false
                if (found.isEmpty()) {
                    Toast.makeText(context, "لم يتم العثور على ملفات ألعاب مدعومة داخل الملف المضغوط", Toast.LENGTH_LONG).show()
                } else {
                    batchQueue = found
                    isBatchDialogOpen = true
                }
            }
        }
    }

    val batchFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            isScanningBatch = true
            adminScope.launch {
                val found = withContext(Dispatchers.IO) {
                    AdminApiClient.extractBatchGamesFromFolder(context, treeUri, selectedPlatform)
                }
                isScanningBatch = false
                if (found.isEmpty()) {
                    Toast.makeText(context, "لم يتم العثور على ملفات ألعاب مدعومة داخل هذا المجلد", Toast.LENGTH_LONG).show()
                } else {
                    batchQueue = found
                    isBatchDialogOpen = true
                }
            }
        }
    }

    val batchMultiPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            isScanningBatch = true
            adminScope.launch {
                val found = withContext(Dispatchers.IO) {
                    AdminApiClient.extractBatchGamesFromUris(context, uris, selectedPlatform)
                }
                isScanningBatch = false
                if (found.isEmpty()) {
                    Toast.makeText(context, "لم يتم العثور على ملفات ألعاب مدعومة بين الملفات المحددة", Toast.LENGTH_LONG).show()
                } else {
                    batchQueue = found
                    isBatchDialogOpen = true
                }
            }
        }
    }

    fun startSequentialBatchUpload(itemsToUpload: List<AdminApiClient.BatchDetectedGame>) {
        if (itemsToUpload.isEmpty() || fgUpload.isUploading) return
        ensureNotificationPermissionForUploads()
        lastPublishedMessage = ""
        val jobs = itemsToUpload.map { item ->
            AdminUploadForegroundService.GameUploadJob(
                title = item.title,
                description = "",
                category = selectedCategory,
                platform = item.platform,
                coverUri = item.coverUri,
                coverUrlInput = "",
                romUri = item.romUri,
                romUrlInput = "",
                isBatchItem = true
            )
        }
        AdminUploadForegroundService.enqueueBatchGames(context, jobs)
        Toast.makeText(
            context,
            "بدأ رفع ${jobs.size} لعبة في الخلفية بسرعة مضاعفة — يمكنك مغادرة التطبيق بأمان",
            Toast.LENGTH_LONG
        ).show()
        isBatchDialogOpen = false
        batchQueue = emptyList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "رجوع", tint = textPrimary)
                    }
                    Column {
                        Text(
                            text = "إدارة ألعاب PS1",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "الألعاب المضافة هنا تظهر فوراً في زر «تحميل ألعاب» بالتطبيق الرئيسي",
                            fontSize = 11.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
                IconButton(onClick = {
                    reloadR2Storage(forceRefresh = true)
                    when (activeSubTab) {
                        0 -> reloadGames()
                        1 -> reloadConfig()
                        else -> reloadEmulators()
                    }
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = primaryAccent)
                }
            }
        }

        // Sub-tab switcher: Games Catalog | PS1 Config & BIOS | Multi-Emulators
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (activeSubTab == 0) primaryAccent else panel,
                    border = BorderStroke(1.dp, if (activeSubTab == 0) primaryAccent else border),
                    modifier = Modifier.weight(1f).clickable { activeSubTab = 0 }
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = null,
                            tint = if (activeSubTab == 0) Color.White else textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "الألعاب",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (activeSubTab == 0) Color.White else textPrimary,
                            maxLines = 1
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (activeSubTab == 2) primaryAccent else panel,
                    border = BorderStroke(1.dp, if (activeSubTab == 2) primaryAccent else border),
                    modifier = Modifier.weight(1f).clickable { activeSubTab = 2 }
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DevicesOther,
                            contentDescription = null,
                            tint = if (activeSubTab == 2) Color.White else textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "المحاكيات",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (activeSubTab == 2) Color.White else textPrimary,
                            maxLines = 1
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (activeSubTab == 1) primaryAccent else panel,
                    border = BorderStroke(1.dp, if (activeSubTab == 1) primaryAccent else border),
                    modifier = Modifier.weight(1f).clickable { activeSubTab = 1 }
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = null,
                            tint = if (activeSubTab == 1) Color.White else textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "BIOS وضبط",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = if (activeSubTab == 1) Color.White else textPrimary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Cloudflare R2 Storage Quota Card (free 10 GB plan usage & remaining)
        item {
            R2StorageQuotaCard(
                stats = r2Stats,
                isLoading = isR2Loading,
                error = r2Error,
                isDark = isDark,
                panel = panel,
                elevated = elevated,
                border = border,
                textPrimary = textPrimary,
                textMuted = textMuted,
                primaryAccent = primaryAccent,
                onRefresh = { reloadR2Storage(forceRefresh = true) }
            )
        }

        // Active Background Upload Card (persists across app switches, tab changes, and screen lock)
        if (fgUpload.isUploading) {
            item {
                BackgroundUploadStatusCard(
                    state = fgUpload,
                    isDark = isDark,
                    panel = panel,
                    elevated = elevated,
                    border = border,
                    textPrimary = textPrimary,
                    textMuted = textMuted,
                    primaryAccent = primaryAccent,
                    onCancel = { AdminUploadForegroundService.requestCancel(context) }
                )
            }
        }

        if (activeSubTab == 2) {
            item {
                MultiEmulatorsManagerCard(
                    emulators = emulators,
                    isLoading = isEmulatorsLoading,
                    isSaving = isSavingEmu,
                    isBulkSyncing = isBulkSyncing,
                    bulkSyncPct = bulkSyncPct,
                    bulkSyncLabel = bulkSyncLabel,
                    uploadingEmuId = uploadingEmuId,
                    uploadingPct = uploadingEmuPct,
                    newEmuId = newEmuId,
                    newEmuName = newEmuName,
                    newEmuShort = newEmuShort,
                    newEmuCoreFile = newEmuCoreFile,
                    newEmuCoreUrl = newEmuCoreUrl,
                    newEmuExtensions = newEmuExtensions,
                    newEmuNeedsBios = newEmuNeedsBios,
                    isDark = isDark,
                    bundledBiosMap = bundledBiosMap,
                    onUploadBundledBios = {
                        if (isBulkSyncing) return@MultiEmulatorsManagerCard
                        isBulkSyncing = true
                        bulkSyncPct = 0
                        bulkSyncLabel = "جاري تجهيز ملفات BIOS المدمجة..."
                        AdminApiClient.syncBundledBiosToServer(
                            context = context,
                            onProgress = { pct, label ->
                                bulkSyncPct = pct
                                bulkSyncLabel = label
                            },
                            callback = { ok, uploadedCount, err ->
                                isBulkSyncing = false
                                if (ok) {
                                    val msg = if (err.isNullOrBlank()) {
                                        "تم رفع ملفات BIOS المفتوحة المصدر ($uploadedCount حزم) إلى R2 بنجاح"
                                    } else {
                                        "تم رفع $uploadedCount حزم (ملاحظة: $err)"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    reloadEmulators()
                                } else {
                                    Toast.makeText(context, err ?: "تعذر رفع ملفات BIOS المدمجة", Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    },
                    onUploadBundledCores = {
                        if (isBulkSyncing) return@MultiEmulatorsManagerCard
                        isBulkSyncing = true
                        bulkSyncPct = 0
                        bulkSyncLabel = "جاري تجهيز الملفات المدمجة..."
                        AdminApiClient.syncBundledCoresToServer(
                            context = context,
                            onProgress = { pct, label ->
                                bulkSyncPct = pct
                                bulkSyncLabel = label
                            },
                            callback = { ok, uploadedCount, err ->
                                isBulkSyncing = false
                                if (ok) {
                                    val msg = if (err.isNullOrBlank()) {
                                        "تم رفع جميع المحاكيات المدمجة ($uploadedCount ملف) إلى R2 بنجاح"
                                    } else {
                                        "تم رفع $uploadedCount ملف (ملاحظة: $err)"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    reloadEmulators()
                                } else {
                                    Toast.makeText(context, err ?: "تعذر رفع الملفات المدمجة", Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    },
                    onSyncAllServerSide = {
                        if (isBulkSyncing) return@MultiEmulatorsManagerCard
                        isBulkSyncing = true
                        bulkSyncPct = 35
                        bulkSyncLabel = "جاري مزامنة جميع المحاكيات الـ 10 من Libretro إلى R2..."
                        AdminApiClient.syncAllEmulatorsServerSide(context) { ok, syncedCount, list, err ->
                            isBulkSyncing = false
                            bulkSyncPct = 100
                            if (ok) {
                                if (list.isNotEmpty()) emulators = list else reloadEmulators()
                                Toast.makeText(context, "تمت مزامنة $syncedCount محاكي بنجاح على السيرفر (R2)", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(context, err ?: "تعذرت المزامنة التلقائية من السيرفر", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onNewIdChange = { newEmuId = it },
                    onNewNameChange = { newEmuName = it },
                    onNewShortChange = { newEmuShort = it },
                    onNewCoreFileChange = { newEmuCoreFile = it },
                    onNewCoreUrlChange = { newEmuCoreUrl = it },
                    onNewExtChange = { newEmuExtensions = it },
                    onNewNeedsBiosChange = { newEmuNeedsBios = it },
                    onAddEmulator = {
                        if (newEmuId.isBlank() || newEmuName.isBlank()) {
                            Toast.makeText(context, "يرجى إدخال معرف المحاكي واسمه", Toast.LENGTH_SHORT).show()
                            return@MultiEmulatorsManagerCard
                        }
                        isSavingEmu = true
                        AdminApiClient.saveEmulator(
                            context = context,
                            id = newEmuId,
                            name = newEmuName,
                            shortName = newEmuShort,
                            coreFileName = newEmuCoreFile,
                            coreUrl = newEmuCoreUrl,
                            extensions = newEmuExtensions,
                            requiresBios = newEmuNeedsBios,
                            enabled = true
                        ) { ok, _, err ->
                            isSavingEmu = false
                            if (ok) {
                                Toast.makeText(context, "تم حفظ المحاكي ومزامنته للتطبيق الرئيسي", Toast.LENGTH_LONG).show()
                                newEmuId = ""; newEmuName = ""; newEmuShort = ""; newEmuCoreFile = ""; newEmuCoreUrl = ""; newEmuExtensions = ""; newEmuNeedsBios = false
                                reloadEmulators()
                            } else {
                                Toast.makeText(context, err ?: "تعذر حفظ المحاكي", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onToggleEnabled = { emu, enabled ->
                        AdminApiClient.saveEmulator(
                            context = context,
                            id = emu.id,
                            name = emu.name,
                            shortName = emu.shortName,
                            coreFileName = emu.coreFileName,
                            coreUrl = emu.coreUrl,
                            extensions = emu.extensions,
                            requiresBios = emu.requiresBios,
                            enabled = enabled
                        ) { ok, _, err ->
                            if (ok) reloadEmulators()
                            else Toast.makeText(context, err ?: "فشل تحديث الحالة", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onUploadCore = { emu ->
                        uploadingEmuId = emu.id
                        uploadingEmuIsCore = true
                        emuAssetPicker.launch(arrayOf("*/*"))
                    },
                    onUploadBios = { emu ->
                        uploadingEmuId = emu.id
                        uploadingEmuIsCore = false
                        emuAssetPicker.launch(arrayOf("*/*"))
                    },
                    onDelete = { emu ->
                        AdminApiClient.deleteEmulator(context, emu.id) { ok, err ->
                            if (ok) {
                                Toast.makeText(context, "تم التحديث بنجاح", Toast.LENGTH_SHORT).show()
                                reloadEmulators()
                            } else {
                                Toast.makeText(context, err ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }
        } else if (activeSubTab == 1) {
            item {
                Ps1EmulatorConfigCard(
                    config = emuConfig,
                    isLoading = isConfigLoading,
                    isSaving = isConfigSaving,
                    isUploadingBios = isUploadingBios,
                    isUploadingCore = isUploadingCore,
                    coreUploadPct = coreUploadPct,
                    biosUrlInput = biosUrlInput,
                    coreUrlInput = coreUrlInput,
                    autoSyncBios = autoSyncBios,
                    audioEnabled = audioEnabled,
                    defaultVolume = defaultVolume,
                    frameSkip = frameSkip,
                    hapticsDefault = hapticsDefault,
                    panel = panel,
                    elevated = elevated,
                    border = border,
                    textPrimary = textPrimary,
                    textMuted = textMuted,
                    primaryAccent = primaryAccent,
                    onBiosUrlChange = { biosUrlInput = it },
                    onCoreUrlChange = { coreUrlInput = it },
                    onAutoSyncChange = { autoSyncBios = it },
                    onAudioEnabledChange = { audioEnabled = it },
                    onDefaultVolumeChange = { defaultVolume = it },
                    onFrameSkipChange = { frameSkip = it },
                    onHapticsDefaultChange = { hapticsDefault = it },
                    onPickBiosClick = { biosPicker.launch(arrayOf("*/*")) },
                    onApplyBundledOpenBiosClick = {
                        isUploadingBios = true
                        AdminApiClient.uploadBundledPs1OpenBios(context) { ok, cfg, err ->
                            isUploadingBios = false
                            if (ok && cfg != null) {
                                applyConfigToState(cfg)
                                Toast.makeText(context, "تم تطبيق OpenBIOS المدمج (512 KB) ومزامنته تلقائياً", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(context, err ?: "فشل تطبيق OpenBIOS المدمج", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onDeleteBiosClick = {
                        isUploadingBios = true
                        AdminApiClient.deletePs1Bios(context) { ok, cfg, err ->
                            isUploadingBios = false
                            if (ok && cfg != null) {
                                applyConfigToState(cfg)
                                Toast.makeText(context, "تم حذف ملف BIOS من السحابة", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, err ?: "فشل حذف ملف BIOS", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onPickCoreClick = { corePicker.launch(arrayOf("*/*")) },
                    onSaveConfigClick = {
                        isConfigSaving = true
                        AdminApiClient.savePs1Config(
                            context = context,
                            biosUrl = biosUrlInput,
                            coreUrl = coreUrlInput,
                            autoSyncBios = autoSyncBios,
                            audioEnabled = audioEnabled,
                            defaultVolume = defaultVolume,
                            frameSkip = frameSkip,
                            hapticsDefault = hapticsDefault
                        ) { ok, cfg, err ->
                            isConfigSaving = false
                            if (ok && cfg != null) {
                                applyConfigToState(cfg)
                                Toast.makeText(context, "تم حفظ إعدادات المحاكي بنجاح وتطبيقها تلقائياً على التطبيق الرئيسي", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(context, err ?: "فشل حفظ الإعدادات", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
            }
        } else {
        // Add / Upload game card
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, tint = primaryAccent)
                        Text("إضافة ونشر لعبة جديدة", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    }

                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("اسم اللعبة", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = descInput,
                        onValueChange = { descInput = it },
                        label = { Text("وصف مختصر (اختياري)", fontFamily = TajawalFontFamily) },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )

                    val platformChoices = if (emulators.isNotEmpty()) emulators.map { it.id to it.shortName }
                    else listOf(
                        "ps1" to "PS1",
                        "ps2" to "PS2",
                        "genesis" to "Sega",
                        "snes" to "SNES",
                        "nes" to "NES",
                        "gba" to "GBA",
                        "gbc" to "GBC",
                        "n64" to "N64",
                        "atari2600" to "Atari",
                        "psp" to "PSP",
                        "nds" to "NDS",
                        "dreamcast" to "Dreamcast",
                        "arcade" to "Arcade"
                    )
                    Text("منصة / محاكي اللعبة", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(platformChoices) { (pid, label) ->
                            val selected = selectedPlatform.equals(pid, true)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) primaryAccent else elevated,
                                border = BorderStroke(1.dp, if (selected) primaryAccent else border),
                                modifier = Modifier.clickable { selectedPlatform = pid }
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (selected) Color.White else textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(categories) { cat ->
                            val selected = selectedCategory == cat
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) primaryAccent.copy(alpha = 0.2f) else elevated,
                                border = BorderStroke(1.dp, if (selected) primaryAccent else border),
                                modifier = Modifier.clickable { selectedCategory = cat }
                            ) {
                                Text(
                                    text = cat,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontFamily = TajawalFontFamily,
                                    color = if (selected) primaryAccent else textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = border)

                    // Cover image section (auto-extracted from ROM archive/folder or picked manually)
                    Text("صورة غلاف اللعبة (تُجلب تلقائياً من ملف اللعبة أو المجلد)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selectedCoverUri != null) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(elevated)
                            ) {
                                AsyncImage(
                                    model = selectedCoverUri,
                                    contentDescription = "معاينة الغلاف",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { coverPicker.launch(arrayOf("image/*")) },
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isPublishing
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (selectedCoverUri != null) "تغيير الصورة" else "اختيار من المعرض", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                        if (selectedCoverUri != null) {
                            Text(
                                text = selectedCoverName,
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    selectedCoverUri = null
                                    selectedCoverName = ""
                                    userPickedCoverManually = false
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إزالة الصورة", tint = CommandRose, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    if (selectedCoverUri == null) {
                        OutlinedTextField(
                            value = coverUrlInput,
                            onValueChange = { coverUrlInput = it },
                            label = { Text("أو رابط مباشر لصورة الغلاف (اختياري)", fontFamily = TajawalFontFamily) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider(color = border)

                    // ROM file OR direct URL
                    Text("ملف اللعبة (.bin / .iso / .chd / .pbp / .img / .zip)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { romPicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isPublishing
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (selectedRomUri != null) "تغيير ملف ROM" else "رفع ملف من الجهاز", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                        }
                        if (selectedRomUri != null) {
                            Text(
                                text = "$selectedRomName (${formatByteSize(selectedRomSize)})",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (selectedRomUri == null) {
                        OutlinedTextField(
                            value = romUrlInput,
                            onValueChange = { romUrlInput = it },
                            label = { Text("أو رابط تحميل مباشر لملف اللعبة", fontFamily = TajawalFontFamily) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        TextButton(
                            onClick = {
                                selectedRomUri = null
                                selectedRomName = ""
                                selectedRomSize = 0L
                            },
                            enabled = !isPublishing
                        ) {
                            Text("إلغاء الملف المحدد واستخدام رابط مباشر", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = CommandRose)
                        }
                    }

                    if (isPublishing) {
                        val speedEta = AdminUploadForegroundService.formatSpeedAndEta(
                            fgUpload.speedBytesPerSec,
                            fgUpload.etaSeconds
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = buildString {
                                    append("$progressStage $progressPct%")
                                    if (progressTotal > 0L) append(" (${formatByteSize(progressSent)} / ${formatByteSize(progressTotal)})")
                                    if (speedEta.isNotEmpty()) append(" • $speedEta")
                                },
                                fontSize = 11.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent,
                                fontWeight = FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = (progressPct / 100f).coerceIn(0f, 1f),
                                color = primaryAccent,
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }

                    if (lastPublishedMessage.isNotBlank() && !isPublishing) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = primaryAccent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(18.dp))
                                Text(
                                    text = lastPublishedMessage,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (titleInput.isBlank()) {
                                Toast.makeText(context, "يرجى إدخال اسم اللعبة", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (selectedRomUri == null && romUrlInput.isBlank()) {
                                Toast.makeText(context, "يرجى اختيار ملف اللعبة أو إدخال رابط مباشر", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            ensureNotificationPermissionForUploads()
                            lastPublishedMessage = ""
                            AdminUploadForegroundService.enqueueSingleGame(
                                context = context,
                                job = AdminUploadForegroundService.GameUploadJob(
                                    title = titleInput.trim(),
                                    description = descInput.trim(),
                                    category = selectedCategory,
                                    platform = selectedPlatform,
                                    coverUri = selectedCoverUri,
                                    coverUrlInput = coverUrlInput.trim(),
                                    romUri = selectedRomUri,
                                    romUrlInput = romUrlInput.trim(),
                                    isBatchItem = false
                                )
                            )
                            Toast.makeText(
                                context,
                                "بدأ الرفع السريع في الخلفية — يمكنك مغادرة التطبيق دون إلغاء التحميل",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        enabled = !isPublishing,
                        colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isPublishing) "جاري النشر ($progressPct%)..." else "إضافة ونشر اللعبة الآن",
                            fontFamily = TajawalFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Batch Multi-Game Upload Card (ZIP pack / Folder / Multi-file)
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = panel,
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, tint = primaryAccent)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "رفع عدة ألعاب دفعة واحدة (فك تلقائي)",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary
                            )
                            Text(
                                text = "اختر ملف ZIP مضغوط أو مجلد كامل وسيتم استخراج كل الألعاب والتعرف على الاسم والمنصة والغلاف تلقائياً.",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }
                    }

                    if (isScanningBatch) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = primaryAccent)
                            Text("جاري فك الملفات والتعرف على الألعاب...", fontSize = 11.5.sp, fontFamily = TajawalFontFamily, color = primaryAccent)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { batchZipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                            enabled = !isScanningBatch && !isBatchUploading && !isPublishing,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ملف ZIP", fontSize = 11.sp, fontFamily = TajawalFontFamily, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { batchFolderPicker.launch(null) },
                            enabled = !isScanningBatch && !isBatchUploading && !isPublishing,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("مجلد كامل", fontSize = 11.sp, fontFamily = TajawalFontFamily, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { batchMultiPicker.launch(arrayOf("*/*")) },
                            enabled = !isScanningBatch && !isBatchUploading && !isPublishing,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.LibraryAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("عدة ملفات", fontSize = 11.sp, fontFamily = TajawalFontFamily, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Published list header
        item {
            val adminPlatformLabel: (String) -> String = { raw ->
                val pid = raw.trim().lowercase().ifBlank { "ps1" }
                emulators.firstOrNull { it.id.equals(pid, true) }?.shortName
                    ?: when (pid) {
                        "ps1" -> "PS1"
                        "ps2" -> "PS2"
                        "genesis", "sega", "megadrive" -> "سيجا"
                        "snes" -> "SNES"
                        "nes" -> "NES"
                        "gba" -> "GBA"
                        "gbc" -> "GBC"
                        "gb" -> "GB"
                        "n64" -> "N64"
                        "psp" -> "PSP"
                        "nds", "ds" -> "NDS"
                        "dreamcast", "dc" -> "Dreamcast"
                        "atari2600" -> "Atari"
                        "arcade" -> "Arcade"
                        else -> pid.uppercase()
                    }
            }
            val countsByPlatform = games.groupingBy { it.platform.trim().lowercase().ifBlank { "ps1" } }.eachCount()
            val filterTabs = listOf(Triple("all", "الكل", games.size)) + countsByPlatform.entries.sortedByDescending { it.value }.map {
                Triple(it.key, adminPlatformLabel(it.key), it.value)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "الألعاب المنشورة (${games.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = primaryAccent)
                        }
                        IconButton(onClick = { reloadGames() }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "تحديث القائمة", tint = primaryAccent, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (filterTabs.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filterTabs, key = { it.first }) { (pid, label, count) ->
                            val selected = selectedStoreFilterPlatform == pid
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) primaryAccent else elevated,
                                border = BorderStroke(1.dp, if (selected) primaryAccent else border),
                                modifier = Modifier.clickable { selectedStoreFilterPlatform = pid }
                            ) {
                                Text(
                                    text = "$label ($count)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (selected) Color.White else textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (gamesError.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CommandRose.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, CommandRose.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = gamesError,
                            fontSize = 11.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = CommandRose,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { reloadGames() }) {
                            Text("إعادة المحاولة", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = primaryAccent)
                        }
                    }
                }
            }
        }

        val displayedGames = if (selectedStoreFilterPlatform == "all") games else games.filter {
            it.platform.trim().lowercase().ifBlank { "ps1" } == selectedStoreFilterPlatform
        }
        if (displayedGames.isEmpty() && !isLoading) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "لا توجد ألعاب منشورة بعد. استخدم النموذج أعلاه لإضافة ألعاب منفردة أو رفع عدة ألعاب دفعة واحدة.",
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(displayedGames, key = { it.id }) { game ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = panel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(elevated),
                            contentAlignment = Alignment.Center
                        ) {
                            if (game.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = game.coverUrl,
                                    contentDescription = game.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.SportsEsports, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(28.dp))
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = game.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${game.category} • ${if (game.romKey.isNotBlank()) "مخزن R2" else "رابط مباشر"} • ${if (game.fileSize > 0L) formatByteSize(game.fileSize) else "حجم غير محدد"}",
                                fontSize = 10.5.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatTimestampArabic(game.createdAt),
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = textMuted
                            )
                        }

                        IconButton(onClick = { deletingGame = game }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "حذف", tint = CommandRose)
                        }
                    }
                }
            }
        }
        }
    }

    deletingGame?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGame = null },
            title = { Text("حذف اللعبة نهائياً", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold) },
            text = { Text("هل تريد حذف «${target.title}» نهائياً من قاعدة البيانات ومساحة التخزين؟", fontFamily = TajawalFontFamily) },
            confirmButton = {
                TextButton(onClick = {
                    AdminApiClient.deletePs1Game(context, target.id) { ok, err ->
                        if (ok) {
                            games = games.filterNot { it.id == target.id }
                            Toast.makeText(context, "تم حذف اللعبة نهائياً من قاعدة البيانات والتخزين", Toast.LENGTH_SHORT).show()
                            reloadGames()
                            reloadR2Storage(forceRefresh = true)
                        } else {
                            Toast.makeText(context, err ?: "تعذر حذف اللعبة", Toast.LENGTH_SHORT).show()
                        }
                    }
                    deletingGame = null
                }) {
                    Text("حذف نهائي", color = CommandRose, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingGame = null }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }

    if (isBatchDialogOpen) {
        val batchPlatformChoices = if (emulators.isNotEmpty()) emulators.map { it.id to it.shortName }
        else listOf(
            "ps1" to "PS1",
            "ps2" to "PS2",
            "genesis" to "سيجا",
            "snes" to "SNES",
            "nes" to "NES",
            "gba" to "GBA",
            "gbc" to "GBC",
            "gb" to "GB",
            "n64" to "N64",
            "psp" to "PSP",
            "nds" to "NDS",
            "dreamcast" to "Dreamcast",
            "atari2600" to "Atari",
            "arcade" to "Arcade"
        )
        val includedItems = batchQueue.filter { it.included }
        AlertDialog(
            onDismissRequest = {
                if (!isBatchUploading) {
                    isBatchDialogOpen = false
                    batchQueue = emptyList()
                    AdminApiClient.clearBatchTempFiles(context)
                }
            },
            title = {
                Text(
                    text = "الألعاب المكتشفة (${batchQueue.size})",
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isBatchUploading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "جاري رفع ($batchUploadedCount / $batchTotalCount): $batchCurrentTitle ($batchCurrentPct%)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = primaryAccent
                            )
                            LinearProgressIndicator(
                                progress = if (batchTotalCount > 0) ((batchUploadedCount + (batchCurrentPct / 100f)) / batchTotalCount).coerceIn(0f, 1f) else 0f,
                                color = primaryAccent,
                                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                    ) {
                        items(batchQueue, key = { it.id }) { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = elevated,
                                border = BorderStroke(1.dp, if (item.included) primaryAccent.copy(alpha = 0.5f) else border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Checkbox(
                                            checked = item.included,
                                            enabled = !isBatchUploading,
                                            onCheckedChange = { checked ->
                                                batchQueue = batchQueue.map { if (it.id == item.id) it.copy(included = checked) else it }
                                            },
                                            modifier = Modifier.size(22.dp)
                                        )
                                        if (item.coverUri != null) {
                                            AsyncImage(
                                                model = item.coverUri,
                                                contentDescription = item.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp))
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            OutlinedTextField(
                                                value = item.title,
                                                onValueChange = { next ->
                                                    batchQueue = batchQueue.map { if (it.id == item.id) it.copy(title = next) else it }
                                                },
                                                singleLine = true,
                                                enabled = !isBatchUploading,
                                                textStyle = LocalTextStyle.current.copy(fontSize = 11.5.sp, fontFamily = TajawalFontFamily),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Text(
                                                text = "${item.romFileName} • ${formatByteSize(item.romSize)}",
                                                fontSize = 9.5.sp,
                                                fontFamily = TajawalFontFamily,
                                                color = textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        items(batchPlatformChoices) { (pid, label) ->
                                            val sel = item.platform.equals(pid, true)
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (sel) primaryAccent else panel,
                                                border = BorderStroke(1.dp, if (sel) primaryAccent else border),
                                                modifier = Modifier.clickable(enabled = !isBatchUploading) {
                                                    batchQueue = batchQueue.map { if (it.id == item.id) it.copy(platform = pid) else it }
                                                }
                                            ) {
                                                Text(
                                                    text = label,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = TajawalFontFamily,
                                                    color = if (sel) Color.White else textPrimary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { startSequentialBatchUpload(includedItems) },
                    enabled = !isBatchUploading && includedItems.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White)
                ) {
                    Text(
                        text = if (isBatchUploading) "جاري الرفع..." else "رفع الكل (${includedItems.size})",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBatchUploading,
                    onClick = {
                        isBatchDialogOpen = false
                        batchQueue = emptyList()
                        AdminApiClient.clearBatchTempFiles(context)
                    }
                ) {
                    Text("إلغاء", fontFamily = TajawalFontFamily)
                }
            }
        )
    }
}

@Composable
private fun R2StorageQuotaCard(
    stats: AdminR2StorageStats?,
    isLoading: Boolean,
    error: String,
    isDark: Boolean,
    panel: Color,
    elevated: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    primaryAccent: Color,
    onRefresh: () -> Unit
) {
    val percent = (stats?.usedPercent ?: 0f).coerceIn(0f, 100f)
    val barColor = when {
        percent >= 88f -> CommandRose
        percent >= 70f -> Color(0xFFF59E0B)
        else -> if (isDark) CommandEmerald else CommandEmeraldDark
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = panel,
        border = BorderStroke(1.dp, if (stats != null) barColor.copy(alpha = 0.45f) else border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = null,
                        tint = barColor,
                        modifier = Modifier.size(19.dp)
                    )
                    Column {
                        Text(
                            text = "ذاكرة الحفظ في Cloudflare R2",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                        Text(
                            text = "المساحة المجانية الدائمة: ${formatByteSize(stats?.freeLimitBytes ?: (10L * 1024L * 1024L * 1024L))}",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                    }
                }
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = primaryAccent
                    )
                } else {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث المساحة",
                            tint = primaryAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (stats != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = "المتبقي",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                        Text(
                            text = formatByteSize(stats.remainingBytes),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = barColor
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "المستخدم (${String.format(Locale.US, "%.1f", percent)}%)",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = textMuted
                        )
                        Text(
                            text = formatByteSize(stats.usedBytes),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = (percent / 100f).coerceIn(0f, 1f),
                    color = barColor,
                    trackColor = elevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StorageMiniStat(
                        label = "الألعاب (${stats.gamesCount})",
                        value = formatByteSize(stats.gamesBytes),
                        elevated = elevated,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    StorageMiniStat(
                        label = "أغلفة وموارد (${stats.assetsCount})",
                        value = formatByteSize(stats.assetsBytes),
                        elevated = elevated,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    StorageMiniStat(
                        label = "أخرى (${stats.otherCount})",
                        value = formatByteSize(stats.otherBytes),
                        elevated = elevated,
                        border = border,
                        textPrimary = textPrimary,
                        textMuted = textMuted,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "إجمالي الملفات: ${stats.objectCount}",
                        fontSize = 10.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted
                    )
                    if (stats.truncated) {
                        Text(
                            text = "تم حساب أول 30,000 ملف",
                            fontSize = 10.sp,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFFF59E0B)
                        )
                    }
                }
            } else if (error.isNotBlank()) {
                Text(
                    text = error,
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = CommandRose
                )
            } else {
                Text(
                    text = "جاري فحص مساحة التخزين المستخدمة والمتبقية...",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textMuted
                )
            }
        }
    }
}

@Composable
private fun StorageMiniStat(
    label: String,
    value: String,
    elevated: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = elevated,
        border = BorderStroke(1.dp, border),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                fontSize = 9.sp,
                fontFamily = TajawalFontFamily,
                color = textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BackgroundUploadStatusCard(
    state: AdminUploadForegroundService.UploadUiState,
    isDark: Boolean,
    panel: Color,
    elevated: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    primaryAccent: Color,
    onCancel: () -> Unit
) {
    val speedEta = AdminUploadForegroundService.formatSpeedAndEta(
        state.speedBytesPerSec,
        state.etaSeconds
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = primaryAccent.copy(alpha = if (isDark) 0.14f else 0.08f),
        border = BorderStroke(1.2.dp, primaryAccent.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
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
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.2.dp,
                        color = primaryAccent
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.isBatch && state.queueTotal > 1) {
                                "رفع بالخلفية (${state.queueCompleted + state.queueFailed + 1}/${state.queueTotal}): ${state.currentTitle}"
                            } else {
                                "رفع بالخلفية: ${state.currentTitle.ifBlank { "لعبة" }}"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = TajawalFontFamily,
                            color = textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.stageLabel.ifBlank { "جاري الرفع..." },
                            fontSize = 10.5.sp,
                            fontFamily = TajawalFontFamily,
                            color = primaryAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "إلغاء الرفع",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = CommandRose
                    )
                }
            }

            LinearProgressIndicator(
                progress = (state.progressPercent / 100f).coerceIn(0f, 1f),
                color = primaryAccent,
                trackColor = elevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append("${state.progressPercent}%")
                        if (state.totalBytes > 0L) {
                            append(" • ${formatByteSize(state.sentBytes)} / ${formatByteSize(state.totalBytes)}")
                        }
                    },
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
                if (speedEta.isNotEmpty()) {
                    Text(
                        text = speedEta,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = primaryAccent
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = panel,
                border = BorderStroke(0.5.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = primaryAccent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "يستمر الرفع بالخلفية حتى عند إغلاق الشاشة • تسريع 3 أجزاء متوازية × 10 MB",
                        fontSize = 9.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = textMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun Ps1EmulatorConfigCard(
    config: AdminPs1EmulatorConfig,
    isLoading: Boolean,
    isSaving: Boolean,
    isUploadingBios: Boolean,
    isUploadingCore: Boolean,
    coreUploadPct: Int,
    biosUrlInput: String,
    coreUrlInput: String,
    autoSyncBios: Boolean,
    audioEnabled: Boolean,
    defaultVolume: Float,
    frameSkip: Int,
    hapticsDefault: Boolean,
    panel: Color,
    elevated: Color,
    border: Color,
    textPrimary: Color,
    textMuted: Color,
    primaryAccent: Color,
    onBiosUrlChange: (String) -> Unit,
    onCoreUrlChange: (String) -> Unit,
    onAutoSyncChange: (Boolean) -> Unit,
    onAudioEnabledChange: (Boolean) -> Unit,
    onDefaultVolumeChange: (Float) -> Unit,
    onFrameSkipChange: (Int) -> Unit,
    onHapticsDefaultChange: (Boolean) -> Unit,
    onPickBiosClick: () -> Unit,
    onApplyBundledOpenBiosClick: () -> Unit,
    onDeleteBiosClick: () -> Unit,
    onPickCoreClick: () -> Unit,
    onSaveConfigClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // BIOS Section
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Memory, contentDescription = null, tint = primaryAccent)
                        Text("إدارة ملف BIOS المركزي", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                    }
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = primaryAccent)
                    }
                }
                Text(
                    text = "يرفع ملف BIOS هنا مرة واحدة فقط، ويقوم التطبيق الرئيسي بتنزيله وتحديثه تلقائياً في الخلفية بدون أي تدخل من المستخدم.",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textMuted
                )

                if (config.biosFileName.isNotBlank() || config.biosUrl.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = elevated,
                        border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = config.biosFileName.ifBlank { "BIOS مرتبط عبر رابط" },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = primaryAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (config.biosFileSize > 0L) {
                                    Text(
                                        text = "الحجم: ${formatByteSize(config.biosFileSize)}",
                                        fontSize = 10.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textMuted
                                    )
                                }
                            }
                            IconButton(onClick = onDeleteBiosClick, enabled = !isUploadingBios) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "حذف BIOS", tint = CommandRose)
                            }
                        }
                    }
                }

                Button(
                    onClick = onPickBiosClick,
                    enabled = !isUploadingBios,
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isUploadingBios) "جاري رفع ملف BIOS..." else "رفع ملف BIOS (.bin) إلى السحابة",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                }

                OutlinedButton(
                    onClick = onApplyBundledOpenBiosClick,
                    enabled = !isUploadingBios,
                    shape = RoundedCornerShape(11.dp),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Icon(Icons.Default.Verified, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "تطبيق OpenBIOS المدمج (512 KB - MIT) تلقائياً",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        color = Color(0xFF10B981)
                    )
                }

                OutlinedTextField(
                    value = biosUrlInput,
                    onValueChange = onBiosUrlChange,
                    label = { Text("أو رابط مباشر لملف BIOS (اختياري)", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Optional Libretro Core Section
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.SettingsApplications, contentDescription = null, tint = primaryAccent)
                    Text("محرك تشغيل PS1 (اختياري)", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                }
                Text(
                    text = "اتركه فارغاً لاستخدام المحرك الرسمي التلقائي، أو ارفع نسخة مخصصة (.zip / .so).",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textMuted
                )

                if (config.coreFileName.isNotBlank()) {
                    Text(
                        text = "المحرك الحالي: ${config.coreFileName}${if (config.coreFileSize > 0L) " (${formatByteSize(config.coreFileSize)})" else ""}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = primaryAccent
                    )
                }

                if (isUploadingCore) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("جاري رفع المحرك... $coreUploadPct%", fontSize = 11.sp, fontFamily = TajawalFontFamily, color = primaryAccent)
                        LinearProgressIndicator(
                            progress = (coreUploadPct / 100f).coerceIn(0f, 1f),
                            color = primaryAccent,
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                }

                OutlinedButton(
                    onClick = onPickCoreClick,
                    enabled = !isUploadingCore,
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("رفع ملف المحرك (.so أو .zip)", fontFamily = TajawalFontFamily, fontSize = 12.sp)
                }

                OutlinedTextField(
                    value = coreUrlInput,
                    onValueChange = onCoreUrlChange,
                    label = { Text("أو رابط تحميل مباشر للمحرك (اختياري)", fontFamily = TajawalFontFamily) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Default Emulator Runtime Options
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = primaryAccent)
                    Text("الإعدادات الافتراضية لتشغيل الألعاب", fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("مزامنة BIOS تلقائياً للمستخدمين", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                        Text("تحميل وتحديث الملف بصمت عند دخول غرفة الألعاب", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textMuted)
                    }
                    Switch(checked = autoSyncBios, onCheckedChange = onAutoSyncChange)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("تفعيل صوت الألعاب افتراضياً", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                        Text("تشغيل محرك الصوت تلقائياً مع بداية اللعبة", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textMuted)
                    }
                    Switch(checked = audioEnabled, onCheckedChange = onAudioEnabledChange)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("اهتزاز عصا التحكم افتراضياً", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                        Text("تفعيل الاستجابة اللمسية للأزرار الافتراضية", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = textMuted)
                    }
                    Switch(checked = hapticsDefault, onCheckedChange = onHapticsDefaultChange)
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("مستوى الصوت الافتراضي", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                        Text("${(defaultVolume * 100).toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = primaryAccent)
                    }
                    Slider(
                        value = defaultVolume,
                        onValueChange = onDefaultVolumeChange,
                        valueRange = 0f..1f
                    )
                }

                Text("تخطي الإطارات (Frame Skip)", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = textPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (skipVal in 0..4) {
                        val active = frameSkip == skipVal
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) primaryAccent else elevated,
                            border = BorderStroke(1.dp, if (active) primaryAccent else border),
                            modifier = Modifier.weight(1f).clickable { onFrameSkipChange(skipVal) }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "$skipVal",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color.White else textPrimary
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onSaveConfigClick,
                    enabled = !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isSaving) "جاري الحفظ..." else "حفظ إعدادات المحاكي",
                        fontFamily = TajawalFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MultiEmulatorsManagerCard(
    emulators: List<AdminEmulatorItem>,
    isLoading: Boolean,
    isSaving: Boolean,
    isBulkSyncing: Boolean,
    bulkSyncPct: Int,
    bulkSyncLabel: String,
    uploadingEmuId: String?,
    uploadingPct: Int,
    newEmuId: String,
    newEmuName: String,
    newEmuShort: String,
    newEmuCoreFile: String,
    newEmuCoreUrl: String,
    newEmuExtensions: String,
    newEmuNeedsBios: Boolean,
    isDark: Boolean,
    bundledBiosMap: Map<String, AdminApiClient.BundledBiosInfo>,
    onUploadBundledBios: () -> Unit,
    onUploadBundledCores: () -> Unit,
    onSyncAllServerSide: () -> Unit,
    onNewIdChange: (String) -> Unit,
    onNewNameChange: (String) -> Unit,
    onNewShortChange: (String) -> Unit,
    onNewCoreFileChange: (String) -> Unit,
    onNewCoreUrlChange: (String) -> Unit,
    onNewExtChange: (String) -> Unit,
    onNewNeedsBiosChange: (Boolean) -> Unit,
    onAddEmulator: () -> Unit,
    onToggleEnabled: (AdminEmulatorItem, Boolean) -> Unit,
    onUploadCore: (AdminEmulatorItem) -> Unit,
    onUploadBios: (AdminEmulatorItem) -> Unit,
    onDelete: (AdminEmulatorItem) -> Unit
) {
    val panel = if (isDark) ConsolePanelDark else ConsolePanelLight
    val elevated = if (isDark) ConsoleElevatedDark else ConsoleElevatedLight
    val border = if (isDark) ConsoleBorderDark else ConsoleBorderLight
    val textPrimary = if (isDark) ConsoleTextPrimaryDark else ConsoleTextPrimaryLight
    val textMuted = if (isDark) ConsoleTextMutedDark else ConsoleTextMutedLight
    val primaryAccent = if (isDark) CommandEmerald else CommandEmeraldDark

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Bundled official cores & one-tap sync card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF10B981).copy(alpha = if (isDark) 0.14f else 0.10f),
            border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Verified, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(20.dp))
                    Text(
                        text = "ملفات المحاكيات مدمجة وجاهزة تلقائياً ✓",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = TajawalFontFamily,
                        color = Color(0xFF10B981)
                    )
                }
                Text(
                    text = "يحتوي تطبيق الأدمن على 13 ملف نواة حقيقي + 4 ملفات BIOS مفتوحة المصدر مدمجة ومفحوصة (PS1 OpenBIOS, GBA BIOS, GB/GBC Boot ROMs) — وباقي المنصات لا تتطلب BIOS.",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )

                if (isBulkSyncing) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "$bulkSyncLabel ($bulkSyncPct%)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = primaryAccent
                        )
                        LinearProgressIndicator(
                            progress = (bulkSyncPct / 100f).coerceIn(0f, 1f),
                            color = Color(0xFF10B981),
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                }

                Button(
                    onClick = onUploadBundledCores,
                    enabled = !isBulkSyncing && uploadingEmuId == null,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "رفع المحاكيات المدمجة (13 ملف) إلى R2",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily
                    )
                }

                Button(
                    onClick = onUploadBundledBios,
                    enabled = !isBulkSyncing && uploadingEmuId == null,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "رفع ملفات BIOS المدمجة (PS1 / GBA / GBC) إلى R2",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily
                    )
                }

                OutlinedButton(
                    onClick = onSyncAllServerSide,
                    enabled = !isBulkSyncing && uploadingEmuId == null,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, tint = primaryAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "مزامنة جميع المحاكيات الـ 10 من السيرفر تلقائياً",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = TajawalFontFamily,
                        color = primaryAccent
                    )
                }
            }
        }

        // Info banner
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = primaryAccent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "نظام تعدد المحاكيات (Libretro)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = primaryAccent
                )
                Text(
                    text = "يمكنك تفعيل/تعطيل أي محاكي أو إضافة محاكي Libretro جديد برفع ملف (.so أو .so.zip) أو رابط مباشر، وسيتزامن تلقائياً داخل التطبيق الرئيسي.",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
            }
        }

        // Add custom emulator form
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = panel,
            border = BorderStroke(1.dp, border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "إضافة محاكي جديد",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = textPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = newEmuId,
                        onValueChange = onNewIdChange,
                        label = { Text("المعرف (مثل psp)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = newEmuShort,
                        onValueChange = onNewShortChange,
                        label = { Text("اختصار (PSP)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }
                OutlinedTextField(
                    value = newEmuName,
                    onValueChange = onNewNameChange,
                    label = { Text("الاسم الكامل للمحاكي", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newEmuCoreFile,
                    onValueChange = onNewCoreFileChange,
                    label = { Text("اسم نواة Libretro (مثال: ppsspp_libretro_android.so)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newEmuCoreUrl,
                    onValueChange = onNewCoreUrlChange,
                    label = { Text("رابط تحميل النواة مباشر (اختياري)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newEmuExtensions,
                    onValueChange = onNewExtChange,
                    label = { Text("الامتدادات (مثال: iso,cso,pbp)", fontFamily = TajawalFontFamily, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("يتطلب ملف BIOS", fontSize = 12.sp, fontFamily = TajawalFontFamily, color = textPrimary)
                    Switch(checked = newEmuNeedsBios, onCheckedChange = onNewNeedsBiosChange)
                }
                Button(
                    onClick = onAddEmulator,
                    enabled = !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isSaving) "جاري الإضافة..." else "إضافة / تحديث المحاكي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Registered emulators list
        if (isLoading) {
            Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = primaryAccent)
            }
        } else {
            emulators.forEach { emu ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = panel,
                    border = BorderStroke(1.dp, if (emu.enabled) border else Color(0xFF94A3B8).copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${emu.name} (${emu.shortName})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = textPrimary
                                )
                                Text(
                                    text = "النواة: ${emu.coreFileName}",
                                    fontSize = 10.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (emu.extensions.isNotBlank()) {
                                    Text(
                                        text = "الصيغ: ${emu.extensions}",
                                        fontSize = 10.sp,
                                        fontFamily = TajawalFontFamily,
                                        color = textMuted
                                    )
                                }
                            }
                            Switch(checked = emu.enabled, onCheckedChange = { onToggleEnabled(emu, it) })
                        }

                        if (uploadingEmuId == emu.id) {
                            LinearProgressIndicator(
                                progress = (uploadingPct / 100f).coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = primaryAccent
                            )
                            Text("جاري الرفع: $uploadingPct%", fontSize = 10.5.sp, fontFamily = TajawalFontFamily, color = primaryAccent)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { onUploadCore(emu) },
                                enabled = uploadingEmuId == null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (emu.coreUrl.isNotBlank()) "تحديث النواة" else "رفع .so/.zip", fontSize = 11.sp, fontFamily = TajawalFontFamily)
                            }
                            OutlinedButton(
                                onClick = { onUploadBios(emu) },
                                enabled = uploadingEmuId == null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (emu.biosUrl.isNotBlank()) "تحديث BIOS" else "رفع BIOS", fontSize = 11.sp, fontFamily = TajawalFontFamily)
                            }
                            if (!emu.id.equals("ps1", true)) {
                                IconButton(
                                    onClick = { onDelete(emu) },
                                    modifier = Modifier.size(36.dp).background(Color(0xFFDC2626).copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                                ) {
                                    Icon(
                                        imageVector = if (emu.isBuiltin) Icons.Default.VisibilityOff else Icons.Default.Delete,
                                        contentDescription = if (emu.isBuiltin) "تعطيل" else "حذف",
                                        tint = Color(0xFFDC2626),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        val biosInfo = bundledBiosMap[emu.id.lowercase()]
                        if (biosInfo != null) {
                            val badgeColor = when (biosInfo.status) {
                                "open_source_bundled" -> Color(0xFF2563EB)
                                "not_required" -> Color(0xFF10B981)
                                else -> Color(0xFFF59E0B)
                            }
                            Text(
                                text = biosInfo.description,
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = badgeColor
                            )
                            if (biosInfo.optionalRetailNote.isNotBlank()) {
                                Text(
                                    text = biosInfo.optionalRetailNote,
                                    fontSize = 9.5.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = textMuted
                                )
                            }
                        }

                        if (emu.coreUrl.isNotBlank() || emu.biosUrl.isNotBlank()) {
                            Text(
                                text = buildString {
                                    if (emu.coreUrl.isNotBlank()) append("✓ نواة جاهزة ")
                                    if (emu.biosUrl.isNotBlank()) append("• ✓ BIOS مرفوع (${emu.biosFileName})")
                                },
                                fontSize = 10.sp,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF10B981)
                            )
                        }
                    }
                }
            }
        }
    }
}
