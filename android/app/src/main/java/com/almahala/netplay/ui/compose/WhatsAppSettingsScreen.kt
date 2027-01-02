package com.almahala.netplay.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.AppUpdateActivity
import com.almahala.netplay.AuthActivity
import com.almahala.netplay.AutoGeoLocationManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.network.AppInfoHelper
import com.almahala.netplay.network.AppUpdateManager
import com.almahala.netplay.network.CloudflareClient
import com.almahala.netplay.network.GlobalV2RayManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

// 15 Available Tones
val APP_TONES_LIST = listOf(
    "None (صامت)",
    "Default (افتراضي)",
    "Apex",
    "Beacon",
    "Aurora",
    "Chime",
    "Crystal",
    "Horizon",
    "Pulse",
    "Reflection",
    "Ripple",
    "Stellar",
    "Stream",
    "Velvet",
    "Zen"
)

// Supported Languages (label to ISO code)
val APP_LANGUAGES_OPTIONS = listOf(
    "العربية (اللغة الرسمية للتطبيق)" to "ar",
    "English (الإنكليزية)" to "en",
    "فارسی (الفارسية)" to "fa",
    "Kurdî (الكردية)" to "ku",
    "Türkçe (التركية)" to "tr",
    "Deutsch (الألمانية)" to "de",
    "Français (الفرنسية)" to "fr",
    "Español (الإسبانية)" to "es"
)

// Accent color options
private val ACCENT_COLOR_OPTIONS = listOf(
    Triple("#0878F9", "أزرق زجاجي (افتراضي)", Color(0xFF0878F9)),
    Triple("#2563EB", "أزرق ملكي", Color(0xFF2563EB)),
    Triple("#0EA5E9", "سماوي مشرق", Color(0xFF0EA5E9)),
    Triple("#6366F1", "نيلي عصري", Color(0xFF6366F1)),
    Triple("#0D9488", "تركوازي هادئ", Color(0xFF0D9488)),
    Triple("#7C3AED", "بنفسجي ناعم", Color(0xFF7C3AED))
)

private fun normalizeVibrateArabic(raw: String): String = when (raw) {
    "short", "قصير" -> "قصير"
    "long", "طويل" -> "طويل"
    "off", "إيقاف" -> "إيقاف"
    else -> "افتراضي"
}

private fun languageDisplayName(codeOrLabel: String): String {
    APP_LANGUAGES_OPTIONS.firstOrNull { it.second == codeOrLabel || it.first == codeOrLabel }?.let {
        return it.first
    }
    return "العربية (اللغة الرسمية للتطبيق)"
}

private fun accentDisplayName(hex: String): String {
    ACCENT_COLOR_OPTIONS.firstOrNull { it.first.equals(hex, true) }?.let { return it.second }
    return "أزرق زجاجي (افتراضي)"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppSettingsScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        AppSettingsManager.initIfNeeded(context)
    }

    // Appearance state
    var theme by remember { mutableStateOf(AppSettingsManager.getTheme(context)) }
    var bgTheme by remember { mutableStateOf(AppSettingsManager.getBgTheme(context)) }
    var accentColor by remember { mutableStateOf(AppSettingsManager.getAccentColor(context)) }
    var statusBarEdge by remember { mutableStateOf(AppSettingsManager.isStatusBarEdge(context)) }
    var chatFontSize by remember { mutableStateOf(AppSettingsManager.getChatFontSize(context)) }
    var sendOnEnter by remember { mutableStateOf(AppSettingsManager.isSendOnEnter(context)) }

    // Notifications state
    var notificationsEnabled by remember { mutableStateOf(AppSettingsManager.isNotificationsEnabled(context)) }
    var silentNotifications by remember { mutableStateOf(AppSettingsManager.isSilentNotifications(context)) }
    var popupNotification by remember { mutableStateOf(AppSettingsManager.isPopupNotification(context)) }
    var messageTone by remember { mutableStateOf(AppSettingsManager.getMessageTone(context)) }
    var messageVibrate by remember { mutableStateOf(normalizeVibrateArabic(AppSettingsManager.getMessageVibrate(context))) }
    var inAppSounds by remember { mutableStateOf(AppSettingsManager.isInAppSounds(context)) }
    var messagePreview by remember { mutableStateOf(AppSettingsManager.isMessagePreview(context)) }
    var groupTone by remember { mutableStateOf(AppSettingsManager.getGroupTone(context)) }
    var callRingtone by remember { mutableStateOf(AppSettingsManager.getCallRingtone(context)) }

    // Privacy & Security state (bound to real AppSettingsManager reactive states)
    var lastSeenPrivacy by remember { mutableStateOf(AppSettingsManager.getLastSeen(context)) }
    var profilePhotoPrivacy by remember { mutableStateOf(AppSettingsManager.getProfilePhoto(context)) }
    var aboutPrivacy by remember { mutableStateOf(AppSettingsManager.getAboutPrivacy(context)) }
    var statusPrivacy by remember { mutableStateOf(AppSettingsManager.getStatusPrivacy(context)) }
    var groupsPrivacy by remember { mutableStateOf(AppSettingsManager.getGroupsPrivacy(context)) }
    var readReceipts by remember { mutableStateOf(AppSettingsManager.isReadReceipts(context)) }
    var hideOnline by remember { mutableStateOf(AppSettingsManager.isHideOnline(context)) }
    val screenshotBlock by remember {
        AppSettingsManager.initIfNeeded(context)
        AppSettingsManager.isScreenshotBlockState
    }
    val roomScreenshotBlock by remember {
        AppSettingsManager.initIfNeeded(context)
        AppSettingsManager.isRoomScreenshotBlockState
    }
    var appLock by remember { mutableStateOf(AppSettingsManager.isAppLock(context)) }
    var twoStepPin by remember { mutableStateOf(AppSettingsManager.getTwoStepPin(context)) }

    // Storage & Data state (real live measurement)
    var storageUsage by remember { mutableStateOf(AppSettingsManager.getStorageDetails(context)) }
    var autoDlWifi by remember { mutableStateOf(AppSettingsManager.isAutoDlWifi(context)) }
    var autoDlData by remember { mutableStateOf(AppSettingsManager.isAutoDlData(context)) }
    var autoPlayVideo by remember { mutableStateOf(AppSettingsManager.isAutoPlayVideo(context)) }
    var callDataSaver by remember { mutableStateOf(AppSettingsManager.isCallDataSaver(context)) }

    // General state
    var appLanguage by remember { mutableStateOf(AppSettingsManager.getLanguage(context)) }
    var vibrateAnswer by remember { mutableStateOf(AppSettingsManager.isVibrateAnswer(context)) }
    var lastBackupTime by remember { mutableStateOf(AppSettingsManager.getLastBackupTime(context)) }

    // Updates & App Info
    val latestAppUpdate by AppUpdateManager.latestUpdateState
    val hasAppUpdate by AppUpdateManager.hasUpdateAvailableState
    val appName = remember { AppInfoHelper.getAppName(context) }
    val appVersionName = remember { AppInfoHelper.getVersionName(context) }
    val appVersionCode = remember { AppInfoHelper.getVersionCode(context) }

    // Profile state
    var currentUser by remember { mutableStateOf(UserManager.getCurrentUser(context)) }
    val accountUsername = currentUser?.username.orEmpty()
    var userName by remember {
        mutableStateOf(
            currentUser?.fullName?.ifEmpty { currentUser?.username ?: "" }
                ?: AppSettingsManager.getUserName(context)
        )
    }
    var userStatus by remember {
        mutableStateOf(currentUser?.role ?: AppSettingsManager.getUserStatus(context))
    }
    var userPhone by remember {
        mutableStateOf(
            currentUser?.phone?.takeIf { it.isNotBlank() && !it.contains("@") }
                ?: AppSettingsManager.getUserPhone(context)
        )
    }
    var userEmail by remember {
        mutableStateOf(
            currentUser?.email?.takeIf { it.isNotBlank() }
                ?: AppSettingsManager.getUserEmail(context)
        )
    }
    var userAvatar by remember { mutableStateOf(currentUser?.avatar ?: "") }
    val autoGeoInfo by AutoGeoLocationManager.currentGeoState
    val isDetectingGeo by AutoGeoLocationManager.isDetectingState
    val resolvedAutoGeoDisplay = remember(autoGeoInfo, currentUser) {
        autoGeoInfo?.formattedDisplay?.takeIf { it.isNotBlank() }
            ?: run {
                val f = currentUser?.countryFlag.orEmpty()
                val n = currentUser?.countryName.orEmpty()
                val c = currentUser?.geoCity.orEmpty()
                when {
                    n.isBlank() -> AppSettingsManager.getUserLocation(context)
                    c.isNotBlank() && !c.equals(n, ignoreCase = true) -> "$f $n • $c".trim()
                    else -> "$f $n".trim()
                }
            }
    }

    // Permissions refresh trigger
    var permissionsRefreshTick by remember { mutableStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionsRefreshTick++
    }

    LaunchedEffect(Unit) {
        storageUsage = withContext(Dispatchers.IO) { AppSettingsManager.getStorageDetails(context) }
        AppUpdateManager.checkForUpdate(context)
        AutoGeoLocationManager.loadCached(context)
        AutoGeoLocationManager.detectAndSyncAutoLocation(context)
        CloudflareClient.checkAuth(context) { ok, refreshed ->
            if (ok && refreshed != null) {
                currentUser = refreshed
                userName = refreshed.fullName.ifEmpty { refreshed.username }
                userStatus = refreshed.role
                userEmail = refreshed.email.takeIf { it.isNotBlank() } ?: AppSettingsManager.getUserEmail(context)
                val serverPhone = refreshed.phone.takeIf { it.isNotBlank() && !it.contains("@") }
                userPhone = serverPhone ?: AppSettingsManager.getUserPhone(context)
                if (refreshed.avatar.isNotBlank()) {
                    userAvatar = refreshed.avatar
                }
            }
        }
    }

    // Dialog states
    var showProfileEditDialog by remember { mutableStateOf(false) }
    var showShareAccountDialog by remember { mutableStateOf(false) }
    var showQrScannerDialog by remember { mutableStateOf(false) }
    var showTonePickerSheet by remember { mutableStateOf<String?>(null) }
    var showVibrateDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showAccentDialog by remember { mutableStateOf(false) }
    var showFontSizeDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showPrivacyDialogKey by remember { mutableStateOf<String?>(null) }
    var showStorageDetailsDialog by remember { mutableStateOf(false) }
    var showMediaAutoDownloadDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var showTwoStepDialog by remember { mutableStateOf(false) }
    var showChangePhoneDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showExportDataDialog by remember { mutableStateOf(false) }
    var exportedJsonText by remember { mutableStateOf("") }
    var showAppAboutDialog by remember { mutableStateOf(false) }

    // Expanded accordions (all sections start collapsed by default)
    var expandedItems by remember { mutableStateOf(emptySet<String>()) }
    fun toggleExpand(id: String) {
        expandedItems = if (expandedItems.contains(id)) expandedItems - id else expandedItems + id
    }

    val tokens = appTokens()

    fun refreshStorage() {
        scope.launch {
            storageUsage = withContext(Dispatchers.IO) { AppSettingsManager.getStorageDetails(context) }
        }
    }

    fun applyThemeSelection(key: String, label: String) {
        if (key == "blue_glass") {
            theme = "blue_glass"
            bgTheme = "blue_glass"
            AppSettingsManager.setTheme(context, "blue_glass")
            AppSettingsManager.setBgTheme(context, "blue_glass")
        } else if (key == "dark") {
            theme = "dark"
            AppSettingsManager.setTheme(context, "dark")
        } else {
            if (theme == "blue_glass" || theme == "dark") {
                theme = "light"
                AppSettingsManager.setTheme(context, "light")
            }
            bgTheme = key
            AppSettingsManager.setBgTheme(context, key)
        }
        Toast.makeText(context, "تم تطبيق: $label", Toast.LENGTH_SHORT).show()
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BlueGlassWaveBackground {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    // Redesigned Blue Glass Hero Header (no search bar!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            BlueGlassHexIconBadge(
                                icon = Icons.Default.Settings,
                                size = 54.dp
                            )
                            Column {
                                Text(
                                    text = "الإعدادات",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = "إدارة حسابك والمظهر والخصوصية",
                                    fontSize = 12.sp,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textSecondary
                                )
                            }
                        }

                        // Glass Back Button
                        Surface(
                            onClick = onNavigateBack,
                            shape = CircleShape,
                            color = tokens.surface,
                            border = BorderStroke(1.1.dp, tokens.border),
                            shadowElevation = if (tokens.isBlueGlass) 5.dp else 1.dp,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ArrowBack,
                                    contentDescription = "رجوع",
                                    tint = tokens.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            ) { paddingValues ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Section 1: Account & Profile
                    item {
                        BlueGlassSectionHeader(
                            title = "الحساب والملف الشخصي",
                            icon = Icons.Default.Person
                        )
                    }

                    item {
                        SettingsAccordionCard(
                            id = "profile",
                            title = "الملف الشخصي وبطاقة الحساب",
                            icon = Icons.Default.Badge,
                            badgeText = if (currentUser?.isAdmin == true) "إدارة" else null,
                            isExpanded = expandedItems.contains("profile"),
                            onToggle = { toggleExpand("profile") }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(tokens.surfaceVariant.copy(alpha = 0.65f))
                                    .border(1.dp, tokens.border, RoundedCornerShape(16.dp))
                                    .clickable { showProfileEditDialog = true }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(contentAlignment = Alignment.BottomEnd) {
                                    val resolvedSelfAvatar = CloudflareClient.resolveAvatarModel(
                                        context, userAvatar, currentUser?.id, currentUser?.username
                                    )
                                    if (resolvedSelfAvatar.toString().isNotBlank()) {
                                        AsyncImage(
                                            model = resolvedSelfAvatar,
                                            contentDescription = userName,
                                            modifier = Modifier
                                                .size(62.dp)
                                                .clip(CircleShape)
                                                .border(2.dp, tokens.primary.copy(alpha = 0.6f), CircleShape),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(62.dp)
                                                .background(tokens.primarySoft, CircleShape)
                                                .border(2.dp, tokens.primary.copy(alpha = 0.5f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = userName,
                                                tint = tokens.primary,
                                                modifier = Modifier.size(34.dp)
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .shadow(3.dp, CircleShape)
                                            .background(
                                                Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark)),
                                                CircleShape
                                            )
                                            .border(1.2.dp, Color.White, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "تعديل",
                                            tint = Color.White,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = userName,
                                        color = tokens.textPrimary,
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (accountUsername.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Surface(
                                            onClick = {
                                                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cb?.setPrimaryClip(ClipData.newPlainText("username", accountUsername))
                                                Toast.makeText(context, "تم نسخ اليوزر @$accountUsername", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = tokens.primarySoft,
                                            border = BorderStroke(0.9.dp, tokens.borderStrong)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "@$accountUsername",
                                                    color = tokens.primaryDark,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = "نسخ",
                                                    tint = tokens.primary,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    val contactMeta = listOf(
                                        userStatus,
                                        userPhone.ifBlank { userEmail }
                                    ).filter { it.isNotBlank() }.joinToString(" • ")
                                    Text(
                                        text = contactMeta,
                                        color = tokens.textSecondary,
                                        fontSize = 11.5.sp,
                                        fontFamily = TajawalFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (resolvedAutoGeoDisplay.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = resolvedAutoGeoDisplay,
                                                color = tokens.primaryDark.copy(alpha = 0.9f),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFamily = TajawalFontFamily,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                Surface(
                                    onClick = { showShareAccountDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    color = tokens.primarySoft,
                                    border = BorderStroke(1.dp, tokens.border),
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.QrCode,
                                            contentDescription = "مشاركة الحساب",
                                            tint = tokens.primary,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                GlassActionPillButton(
                                    label = "تعديل الحساب",
                                    icon = Icons.Default.Edit,
                                    primary = true,
                                    modifier = Modifier.weight(1f),
                                    onClick = { showProfileEditDialog = true }
                                )
                                GlassActionPillButton(
                                    label = "مشاركة المعرّف",
                                    icon = Icons.Default.Share,
                                    primary = false,
                                    modifier = Modifier.weight(1f),
                                    onClick = { showShareAccountDialog = true }
                                )
                            }
                        }
                    }

                    // Section 2: Appearance & Themes
                    item {
                        BlueGlassSectionHeader(
                            title = "المظهر والثيمات",
                            icon = Icons.Default.Palette
                        )
                    }

                    item {
                        SettingsAccordionCard(
                            id = "appearance",
                            title = "الثيم والألوان والخط",
                            icon = Icons.Default.ColorLens,
                            badgeText = if (tokens.isBlueGlass) "أزرق زجاجي" else null,
                            isExpanded = expandedItems.contains("appearance"),
                            onToggle = { toggleExpand("appearance") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "وضع الثيم العام",
                                    subtitle = when (theme) {
                                        "blue_glass" -> "الثيم الأزرق الزجاجي (الافتراضي)"
                                        "dark" -> "داكن"
                                        "light" -> "فاتح"
                                        else -> "تلقائي حسب النظام"
                                    },
                                    icon = Icons.Default.BrightnessMedium,
                                    onClick = { showThemeDialog = true }
                                )

                                Text(
                                    text = "الثيمات المتاحة ومعاينتها الفورية",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = tokens.textPrimary,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                )

                                val bgOptions = listOf(
                                    Triple("blue_glass", "الأزرق الزجاجي (الرئيسي)", "موجات زرقاء ناعمة وخفيفة لكل الواجهات"),
                                    Triple("pure_white", "الأبيض النقي (Pure White)", "الواجهة البيضاء الكلاسيكية الهادئة"),
                                    Triple("stories", "النمط الهادئ (Soft Azure)", "أزرق فاتح موحد ومريح للعين"),
                                    Triple("login", "خلفية تسجيل الدخول", "نفس تدرج شاشة الدخول"),
                                    Triple("slate_light", "السماوي الفاتح (Slate)", "خلفية سماوية خفيفة"),
                                    Triple("dark", "الوضع الداكن (Dark Mode)", "كحلي ليلي أنيق ومريح")
                                )

                                bgOptions.forEach { (key, label, desc) ->
                                    val isSelected = when (key) {
                                        "dark" -> theme == "dark"
                                        "blue_glass" -> theme == "blue_glass" || (theme != "dark" && bgTheme == "blue_glass")
                                        else -> theme != "dark" && theme != "blue_glass" && bgTheme == key
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (isSelected) tokens.primarySoft else tokens.surfaceVariant.copy(alpha = 0.55f))
                                            .border(
                                                width = if (isSelected) 1.6.dp else 1.dp,
                                                color = if (isSelected) tokens.primary else tokens.border,
                                                shape = RoundedCornerShape(16.dp)
                                            )
                                            .clickable { applyThemeSelection(key, label) }
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            ThemePreviewSwatch(themeKey = key)
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column {
                                                Text(
                                                    text = label,
                                                    fontSize = 13.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                                    color = if (isSelected) tokens.primaryDark else tokens.textPrimary
                                                )
                                                Text(
                                                    text = desc,
                                                    fontSize = 11.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = tokens.textSecondary
                                                )
                                            }
                                        }
                                        RadioButton(
                                            selected = isSelected,
                                            onClick = { applyThemeSelection(key, label) },
                                            colors = RadioButtonDefaults.colors(
                                                selectedColor = tokens.primary,
                                                unselectedColor = tokens.textSecondary
                                            )
                                        )
                                    }
                                }

                                SettingsDividerLine()

                                SettingsSubItem(
                                    title = "لون التمييز الأساسي",
                                    subtitle = accentDisplayName(accentColor),
                                    icon = Icons.Default.FormatColorFill,
                                    trailing = {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .shadow(3.dp, CircleShape)
                                                .background(tokens.primary, CircleShape)
                                                .border(1.5.dp, Color.White, CircleShape)
                                        )
                                    },
                                    onClick = { showAccentDialog = true }
                                )

                                SettingsSwitchSubItem(
                                    title = "شريط الحالة ممتد للحواف",
                                    subtitle = "عرض شفاف متناسق مع الثيم",
                                    icon = Icons.Default.Fullscreen,
                                    checked = statusBarEdge,
                                    onCheckedChange = {
                                        statusBarEdge = it
                                        AppSettingsManager.setStatusBarEdge(context, it)
                                    }
                                )

                                SettingsSubItem(
                                    title = "حجم خط الدردشة",
                                    subtitle = "${chatFontSize.toInt()} نقطة (معاينة وتعديل مباشر)",
                                    icon = Icons.Default.FormatSize,
                                    onClick = { showFontSizeDialog = true }
                                )

                                SettingsSwitchSubItem(
                                    title = "إرسال بزر الإدخال (Enter)",
                                    subtitle = "تحويل زر السطر الجديد في الكيبورد لإرسال",
                                    icon = Icons.Default.KeyboardReturn,
                                    checked = sendOnEnter,
                                    onCheckedChange = {
                                        sendOnEnter = it
                                        AppSettingsManager.setSendOnEnter(context, it)
                                    }
                                )
                            }
                        }
                    }

                    // Section 3: Notifications & Sounds
                    item {
                        BlueGlassSectionHeader(
                            title = "الإشعارات والأصوات",
                            icon = Icons.Default.Notifications
                        )
                    }

                    item {
                        SettingsAccordionCard(
                            id = "notifications",
                            title = "التنبيهات والنغمات والاهتزاز",
                            icon = Icons.Default.NotificationsActive,
                            badgeText = if (notificationsEnabled && !silentNotifications) "نشط" else "صامت",
                            isExpanded = expandedItems.contains("notifications"),
                            onToggle = { toggleExpand("notifications") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSwitchSubItem(
                                    title = "تفعيل الإشعارات",
                                    subtitle = "الرسائل والملفات والمكالمات الواردة",
                                    icon = Icons.Default.Notifications,
                                    checked = notificationsEnabled,
                                    onCheckedChange = {
                                        notificationsEnabled = it
                                        AppSettingsManager.setNotificationsEnabled(context, it)
                                        Toast.makeText(context, if (it) "تم تفعيل الإشعارات" else "تم إيقاف الإشعارات", Toast.LENGTH_SHORT).show()
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "جعل الإشعارات صامتة",
                                    subtitle = "استلام الإشعارات بدون صوت",
                                    icon = Icons.Default.NotificationsOff,
                                    checked = silentNotifications,
                                    onCheckedChange = {
                                        silentNotifications = it
                                        AppSettingsManager.setSilentNotifications(context, it)
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "الإشعارات المنبثقة",
                                    subtitle = "إظهار شريط علوي عند وصول رسالة",
                                    icon = Icons.Default.ChatBubbleOutline,
                                    checked = popupNotification,
                                    onCheckedChange = {
                                        popupNotification = it
                                        AppSettingsManager.setPopupNotification(context, it)
                                    }
                                )

                                SettingsSubItem(
                                    title = "نغمة الرسائل الفردية",
                                    subtitle = messageTone,
                                    icon = Icons.Default.MusicNote,
                                    onClick = { showTonePickerSheet = "message" }
                                )

                                SettingsSubItem(
                                    title = "نغمة المجموعات",
                                    subtitle = groupTone,
                                    icon = Icons.Default.Groups,
                                    onClick = { showTonePickerSheet = "group" }
                                )

                                SettingsSubItem(
                                    title = "نغمة رنين المكالمات",
                                    subtitle = callRingtone,
                                    icon = Icons.Default.RingVolume,
                                    onClick = { showTonePickerSheet = "call" }
                                )

                                SettingsSubItem(
                                    title = "نمط الاهتزاز",
                                    subtitle = messageVibrate,
                                    icon = Icons.Default.Vibration,
                                    onClick = { showVibrateDialog = true }
                                )

                                SettingsSwitchSubItem(
                                    title = "أصوات داخل التطبيق",
                                    subtitle = "نغمات التفاعل عند استخدام المحادثات",
                                    icon = Icons.Default.VolumeUp,
                                    checked = inAppSounds,
                                    onCheckedChange = {
                                        inAppSounds = it
                                        AppSettingsManager.setInAppSounds(context, it)
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "إظهار معاينة نص الرسالة",
                                    subtitle = "عرض محتوى الرسالة داخل الإشعار",
                                    icon = Icons.Default.Visibility,
                                    checked = messagePreview,
                                    onCheckedChange = {
                                        messagePreview = it
                                        AppSettingsManager.setMessagePreview(context, it)
                                    }
                                )
                            }
                        }
                    }

                    // Section 4: Privacy & Security
                    item {
                        BlueGlassSectionHeader(
                            title = "الخصوصية والأمان",
                            icon = Icons.Default.Lock
                        )
                    }

                    item {
                        SettingsAccordionCard(
                            id = "privacy",
                            title = "حماية الحساب والتصوير والقفل",
                            icon = Icons.Default.Shield,
                            badgeText = if (appLock && twoStepPin.length >= 4) "مقفل" else null,
                            isExpanded = expandedItems.contains("privacy"),
                            onToggle = { toggleExpand("privacy") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "آخر ظهور والحالة متصل",
                                    subtitle = lastSeenPrivacy,
                                    icon = Icons.Default.AccessTime,
                                    onClick = { showPrivacyDialogKey = "last_seen" }
                                )

                                SettingsSubItem(
                                    title = "الصورة الشخصية",
                                    subtitle = profilePhotoPrivacy,
                                    icon = Icons.Default.AccountCircle,
                                    onClick = { showPrivacyDialogKey = "profile_photo" }
                                )

                                SettingsSubItem(
                                    title = "النبذة والمعلومات",
                                    subtitle = aboutPrivacy,
                                    icon = Icons.Default.Info,
                                    onClick = { showPrivacyDialogKey = "about" }
                                )

                                SettingsSubItem(
                                    title = "اللحظات والحالة",
                                    subtitle = statusPrivacy,
                                    icon = Icons.Default.CameraAlt,
                                    onClick = { showPrivacyDialogKey = "status" }
                                )

                                SettingsSubItem(
                                    title = "إضافتي إلى المجموعات",
                                    subtitle = groupsPrivacy,
                                    icon = Icons.Default.GroupAdd,
                                    onClick = { showPrivacyDialogKey = "groups" }
                                )

                                SettingsDividerLine()

                                SettingsSwitchSubItem(
                                    title = "مؤشرات قراءة الرسائل (الصحين)",
                                    subtitle = "عرض علامة القراءة الزرقاء في المحادثات",
                                    icon = Icons.Default.DoneAll,
                                    checked = readReceipts,
                                    onCheckedChange = {
                                        readReceipts = it
                                        AppSettingsManager.setReadReceipts(context, it)
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "إخفاء حالة متصل الآن",
                                    subtitle = "إيقاف إرسال نبضة التواجد المباشر",
                                    icon = Icons.Default.VisibilityOff,
                                    checked = hideOnline,
                                    onCheckedChange = {
                                        hideOnline = it
                                        AppSettingsManager.setHideOnline(context, it)
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "حظر لقطات الشاشة وتسجيل الفيديو",
                                    subtitle = "حماية محادثاتك ومكالماتك لدى الطرف الآخر",
                                    icon = Icons.Default.NoPhotography,
                                    checked = screenshotBlock,
                                    onCheckedChange = {
                                        AppSettingsManager.setScreenshotBlock(context, it)
                                        Toast.makeText(
                                            context,
                                            if (it) "تم تفعيل حماية الشاشة للمحادثات" else "تم إيقاف حماية الشاشة للمحادثات",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )

                                SettingsSwitchSubItem(
                                    title = "منع التصوير داخل الغرف",
                                    subtitle = "حماية محتوى الغرف من التسجيل والتصوير",
                                    icon = Icons.Default.Security,
                                    checked = roomScreenshotBlock,
                                    onCheckedChange = {
                                        AppSettingsManager.setRoomScreenshotBlock(context, it)
                                        Toast.makeText(
                                            context,
                                            if (it) "تم تفعيل حماية الغرف" else "تم إيقاف حماية الغرف",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )

                                SettingsDividerLine()

                                SettingsSwitchSubItem(
                                    title = "قفل التطبيق برمز PIN",
                                    subtitle = if (appLock && twoStepPin.length >= 4) "مفعل عند فتح التطبيق" else "يتطلب رمز من 4-6 أرقام",
                                    icon = Icons.Default.Pin,
                                    checked = appLock,
                                    onCheckedChange = { enabled ->
                                        if (enabled && twoStepPin.length < 4) {
                                            showTwoStepDialog = true
                                        } else {
                                            appLock = enabled
                                            AppSettingsManager.setAppLock(context, enabled)
                                            Toast.makeText(
                                                context,
                                                if (enabled) "تم تفعيل قفل التطبيق" else "تم تعطيل قفل التطبيق",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )

                                SettingsSubItem(
                                    title = "إعداد رمز التحقق بخطوتين (PIN)",
                                    subtitle = if (twoStepPin.length >= 4) "مفعل (${twoStepPin.length} أرقام)" else "غير محدد بعد",
                                    icon = Icons.Default.Key,
                                    onClick = { showTwoStepDialog = true }
                                )

                                SettingsDividerLine()

                                val isGlobalV2RayChecked = GlobalV2RayManager.isLocalGlobalEnabled || GlobalV2RayManager.isAdminGlobalForced
                                val globalV2RaySubtitle = when {
                                    GlobalV2RayManager.isStarting -> "جاري تشغيل الاتصال العام..."
                                    GlobalV2RayManager.isAdminGlobalForced && !GlobalV2RayManager.isLocalGlobalEnabled -> "مفعّل تلقائياً لكامل التطبيق من الإدارة"
                                    GlobalV2RayManager.isLocalGlobalEnabled && GlobalV2RayManager.isRunning -> "مفعّل — يمرّر كامل التطبيق عبر الاتصال المشفّر"
                                    GlobalV2RayManager.isLocalGlobalEnabled -> "مفعّل — بانتظار جاهزية الاتصال"
                                    else -> "تمرير كامل التطبيق عبر الاتصال المشفّر للشبكات المحلية (4G+)"
                                }
                                SettingsSwitchSubItem(
                                    title = "تشغيل توراي لكامل التطبيق",
                                    subtitle = globalV2RaySubtitle,
                                    icon = Icons.Default.Bolt,
                                    checked = isGlobalV2RayChecked,
                                    onCheckedChange = { wantOn ->
                                        if (!wantOn && GlobalV2RayManager.isAdminGlobalForced) {
                                            Toast.makeText(
                                                context,
                                                "الوضع العام مُفعّل حالياً من الإدارة",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            return@SettingsSwitchSubItem
                                        }
                                        GlobalV2RayManager.setLocalGlobalEnabled(context, wantOn) { ok, msg ->
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            if (!ok && wantOn) {
                                                // Keep toggle clear only if no server is available at all
                                                GlobalV2RayManager.setLocalGlobalEnabled(context, false, null)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Section 5: Storage & Data
                    item {
                        BlueGlassSectionHeader(
                            title = "التخزين والبيانات",
                            icon = Icons.Default.Storage
                        )
                    }

                    item {
                        val totalUsedMb = storageUsage.totalCacheMb + storageUsage.totalFilesMb
                        val mediaSummary = when {
                            autoDlWifi && autoDlData -> "واي فاي وبيانات الجوال"
                            autoDlWifi -> "عبر الواي فاي فقط"
                            autoDlData -> "عبر بيانات الجوال فقط"
                            else -> "يدوي فقط"
                        }
                        SettingsAccordionCard(
                            id = "storage",
                            title = "المساحة والتنزيل التلقائي",
                            icon = Icons.Default.DataUsage,
                            badgeText = String.format(Locale.US, "%.1f MB", totalUsedMb),
                            isExpanded = expandedItems.contains("storage"),
                            onToggle = { toggleExpand("storage") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "تحليل استخدام مساحة التخزين",
                                    subtitle = String.format(
                                        Locale.US,
                                        "%.1f MB ملفات ومؤقتة • %.1f GB متاح",
                                        totalUsedMb,
                                        storageUsage.availableGb
                                    ),
                                    icon = Icons.Default.PieChart,
                                    onClick = {
                                        refreshStorage()
                                        showStorageDetailsDialog = true
                                    }
                                )

                                SettingsSubItem(
                                    title = "التنزيل التلقائي للوسائط",
                                    subtitle = mediaSummary,
                                    icon = Icons.Default.CloudDownload,
                                    onClick = { showMediaAutoDownloadDialog = true }
                                )

                                SettingsSwitchSubItem(
                                    title = "توفير البيانات أثناء المكالمات",
                                    subtitle = "تقليل استهلاك الإنترنت في المكالمات",
                                    icon = Icons.Default.DataSaverOn,
                                    checked = callDataSaver,
                                    onCheckedChange = {
                                        callDataSaver = it
                                        AppSettingsManager.setCallDataSaver(context, it)
                                    }
                                )

                                SettingsSubItem(
                                    title = "مسح الذاكرة المؤقتة (Cache)",
                                    subtitle = String.format(Locale.US, "تحرير %.1f MB فوراً", storageUsage.totalCacheMb),
                                    icon = Icons.Default.CleaningServices,
                                    onClick = {
                                        scope.launch {
                                            val freed = withContext(Dispatchers.IO) { AppSettingsManager.clearCache(context) }
                                            storageUsage = withContext(Dispatchers.IO) { AppSettingsManager.getStorageDetails(context) }
                                            Toast.makeText(
                                                context,
                                                String.format(Locale.US, "تم تنظيف %.1f MB بنجاح", freed),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Section 6: Account Management, Permissions & General
                    item {
                        BlueGlassSectionHeader(
                            title = "إدارة الحساب والنظام",
                            icon = Icons.Default.Tune
                        )
                    }

                    item {
                        SettingsAccordionCard(
                            id = "account",
                            title = "إجراءات الحساب والبيانات",
                            icon = Icons.Default.ManageAccounts,
                            isExpanded = expandedItems.contains("account"),
                            onToggle = { toggleExpand("account") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "تغيير رقم الهاتف أو المعرّف",
                                    subtitle = userPhone,
                                    icon = Icons.Default.PhoneAndroid,
                                    onClick = { showChangePhoneDialog = true }
                                )

                                SettingsSubItem(
                                    title = "تصدير معلومات الحساب والبيانات",
                                    subtitle = "إنشاء تقرير JSON كامل ومشاركته",
                                    icon = Icons.Default.FileDownload,
                                    onClick = {
                                        exportedJsonText = AppSettingsManager.exportAccountDataJson(context)
                                        showExportDataDialog = true
                                    }
                                )

                                SettingsSubItem(
                                    title = "تسجيل الخروج",
                                    subtitle = "العودة إلى شاشة تسجيل الدخول",
                                    icon = Icons.Default.Logout,
                                    titleColor = Color(0xFFDC2626),
                                    onClick = {
                                        CloudflareClient.clearAuthToken(context)
                                        val intent = Intent(context, AuthActivity::class.java).apply {
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                        }
                                        context.startActivity(intent)
                                    }
                                )

                                SettingsSubItem(
                                    title = "حذف الحساب نهائياً",
                                    subtitle = "مسح البيانات المحلية وإزالة الجلسة",
                                    icon = Icons.Default.DeleteForever,
                                    titleColor = Color(0xFFEF4444),
                                    onClick = { showDeleteAccountDialog = true }
                                )
                            }
                        }
                    }

                    item {
                        SettingsAccordionCard(
                            id = "general",
                            title = "اللغة والأذونات والنسخ الاحتياطي",
                            icon = Icons.Default.Language,
                            isExpanded = expandedItems.contains("general"),
                            onToggle = { toggleExpand("general") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "لغة التطبيق",
                                    subtitle = languageDisplayName(appLanguage),
                                    icon = Icons.Default.Translate,
                                    onClick = { showLanguageDialog = true }
                                )

                                SettingsSwitchSubItem(
                                    title = "اهتزاز عند الرد على المكالمة",
                                    subtitle = "تنبيه لمسي فوري عند بدء الاتصال",
                                    icon = Icons.Default.Vibration,
                                    checked = vibrateAnswer,
                                    onCheckedChange = {
                                        vibrateAnswer = it
                                        AppSettingsManager.setVibrateAnswer(context, it)
                                    }
                                )

                                SettingsSubItem(
                                    title = "النسخ الاحتياطي المحلي للدردشات والإعدادات",
                                    subtitle = if (lastBackupTime.isNotBlank()) "آخر نسخة: $lastBackupTime" else "لم يتم إنشاء نسخة بعد • اضغط للنسخ",
                                    icon = Icons.Default.Backup,
                                    onClick = {
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                AppSettingsManager.createLocalChatBackup(context)
                                            }
                                            if (result.success) {
                                                lastBackupTime = result.formattedTime
                                                refreshStorage()
                                                Toast.makeText(
                                                    context,
                                                    String.format(Locale.US, "تم حفظ النسخة الاحتياطية (%.1f KB)", result.sizeKb),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                Toast.makeText(context, result.error, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                )

                                SettingsSubItem(
                                    title = "أذونات التطبيق والتراخيص",
                                    subtitle = run {
                                        val _tick = permissionsRefreshTick
                                        val all = AppSettingsManager.getPermissionsList()
                                        val granted = all.count { AppSettingsManager.isPermissionGranted(context, it) }
                                        "$granted من ${all.size} أذونات مفعلة"
                                    },
                                    icon = Icons.Default.AdminPanelSettings,
                                    onClick = {
                                        permissionsRefreshTick++
                                        showPermissionsDialog = true
                                    }
                                )
                            }
                        }
                    }

                    // Standalone App Update Glass Card
                    item {
                        BlueGlassSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 20.dp,
                            elevation = 6.dp,
                            showCornerWave = true,
                            accentBorder = hasAppUpdate,
                            onClick = {
                                context.startActivity(Intent(context, AppUpdateActivity::class.java))
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .shadow(4.dp, RoundedCornerShape(13.dp))
                                            .background(
                                                Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark)),
                                                RoundedCornerShape(13.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SystemUpdate,
                                            contentDescription = "تحديث التطبيق",
                                            tint = Color.White,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "تحديث التطبيق",
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = TajawalFontFamily,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = if (hasAppUpdate && latestAppUpdate != null) {
                                                "يتوفر إصدار جديد v${latestAppUpdate!!.versionName} • اضغط للتنزيل"
                                            } else {
                                                "الإصدار الحالي v$appVersionName • التحقق من التحديثات"
                                            },
                                            fontSize = 11.5.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = if (hasAppUpdate) tokens.primary else tokens.textSecondary
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (hasAppUpdate) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = tokens.primary
                                        ) {
                                            Text(
                                                text = "جديد",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = TajawalFontFamily,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ChevronLeft,
                                        contentDescription = "فتح",
                                        tint = tokens.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    // App About Card
                    item {
                        SettingsAccordionCard(
                            id = "about",
                            title = "معلومات التطبيق",
                            icon = Icons.Default.Info,
                            isExpanded = expandedItems.contains("about"),
                            onToggle = { toggleExpand("about") }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSubItem(
                                    title = "اسم التطبيق",
                                    subtitle = appName,
                                    icon = Icons.Default.Apps,
                                    onClick = { showAppAboutDialog = true }
                                )
                                SettingsSubItem(
                                    title = "إصدار التطبيق",
                                    subtitle = "v$appVersionName (بناء $appVersionCode)",
                                    icon = Icons.Default.Verified,
                                    onClick = { showAppAboutDialog = true }
                                )
                                SettingsSubItem(
                                    title = "معرّف الحزمة (Package ID)",
                                    subtitle = context.packageName,
                                    icon = Icons.Default.Code,
                                    onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cb?.setPrimaryClip(ClipData.newPlainText("package", context.packageName))
                                        Toast.makeText(context, "تم نسخ معرّف الحزمة", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        }
                    }

                    // Footer
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "تطبيق $appName • الإصدار v$appVersionName",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textSecondary
                            )
                            Text(
                                text = "رقم البناء: $appVersionCode",
                                fontSize = 11.sp,
                                fontFamily = TajawalFontFamily,
                                color = tokens.textSecondary.copy(alpha = 0.78f)
                            )
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // ALL REAL FUNCTIONAL DIALOGS
    // =========================================================================

    // 1. Theme Mode Dialog
    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text("اختر مظهر التطبيق", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "blue_glass" to "الأزرق الزجاجي (الرئيسي)",
                        "light" to "فاتح كلاسيكي",
                        "dark" to "داكن",
                        "system" to "تلقائي حسب النظام"
                    ).forEach { (mode, label) ->
                        val selected = theme == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) tokens.primarySoft else Color.Transparent)
                                .border(
                                    width = if (selected) 1.3.dp else 0.8.dp,
                                    color = if (selected) tokens.primary else tokens.border,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    theme = mode
                                    AppSettingsManager.setTheme(context, mode)
                                    if (mode == "blue_glass") {
                                        bgTheme = "blue_glass"
                                        AppSettingsManager.setBgTheme(context, "blue_glass")
                                    } else if (mode == "light" && bgTheme == "blue_glass") {
                                        bgTheme = "pure_white"
                                        AppSettingsManager.setBgTheme(context, "pure_white")
                                    }
                                    showThemeDialog = false
                                    Toast.makeText(context, "تم تطبيق الثيم: $label", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ThemePreviewSwatch(
                                themeKey = if (mode == "system") "pure_white" else mode,
                                modifier = Modifier.size(width = 38.dp, height = 30.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                label,
                                fontFamily = TajawalFontFamily,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) tokens.primaryDark else tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    theme = mode
                                    AppSettingsManager.setTheme(context, mode)
                                    if (mode == "blue_glass") {
                                        bgTheme = "blue_glass"
                                        AppSettingsManager.setBgTheme(context, "blue_glass")
                                    } else if (mode == "light" && bgTheme == "blue_glass") {
                                        bgTheme = "pure_white"
                                        AppSettingsManager.setBgTheme(context, "pure_white")
                                    }
                                    showThemeDialog = false
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 2. Accent Color Picker Dialog
    if (showAccentDialog) {
        AlertDialog(
            onDismissRequest = { showAccentDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showAccentDialog = false }) {
                    Text("تم", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text("لون التمييز الأساسي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ACCENT_COLOR_OPTIONS.forEach { (hex, label, color) ->
                        val selected = accentColor.equals(hex, true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) tokens.primarySoft else Color.Transparent)
                                .border(
                                    width = if (selected) 1.3.dp else 0.8.dp,
                                    color = if (selected) color else tokens.border,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    accentColor = hex
                                    AppSettingsManager.setAccentColor(context, hex)
                                    Toast.makeText(context, "تم تطبيق: $label", Toast.LENGTH_SHORT).show()
                                    showAccentDialog = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .background(color, CircleShape)
                                    .border(1.5.dp, Color.White, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                label,
                                fontFamily = TajawalFontFamily,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 3. Chat Font Size Slider Dialog with Live Bubble Preview
    if (showFontSizeDialog) {
        var tempSize by remember { mutableStateOf(chatFontSize) }
        AlertDialog(
            onDismissRequest = { showFontSizeDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        chatFontSize = tempSize
                        AppSettingsManager.setChatFontSize(context, tempSize)
                        showFontSizeDialog = false
                        Toast.makeText(context, "تم حفظ حجم الخط: ${tempSize.toInt()} نقطة", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حفظ", fontFamily = TajawalFontFamily, color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFontSizeDialog = false }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("حجم خط الدردشة (${tempSize.toInt()}sp)", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = tokens.primary,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "مرحباً! هذا مثال مباشر لحجم خط الرسائل.",
                            color = Color.White,
                            fontSize = tempSize.sp,
                            lineHeight = (tempSize + 6f).sp,
                            fontFamily = TajawalFontFamily,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                    Slider(
                        value = tempSize,
                        onValueChange = { tempSize = it },
                        valueRange = 12f..24f,
                        steps = 11,
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.primary,
                            activeTrackColor = tokens.primary
                        )
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("صغير (12)", fontSize = 11.sp, color = tokens.textSecondary, fontFamily = TajawalFontFamily)
                        Text("افتراضي (15)", fontSize = 11.sp, color = tokens.textSecondary, fontFamily = TajawalFontFamily)
                        Text("كبير (24)", fontSize = 11.sp, color = tokens.textSecondary, fontFamily = TajawalFontFamily)
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 4. Privacy Picker Dialog (Last Seen / Profile Photo / About / Status / Groups)
    if (showPrivacyDialogKey != null) {
        val key = showPrivacyDialogKey!!
        val (titleText, currentVal) = when (key) {
            "last_seen" -> "آخر ظهور والحالة متصل" to lastSeenPrivacy
            "profile_photo" -> "من يمكنه رؤية صورتي الشخصية" to profilePhotoPrivacy
            "about" -> "من يمكنه رؤية النبذة" to aboutPrivacy
            "status" -> "من يمكنه رؤية اللحظات والحالة" to statusPrivacy
            else -> "من يمكنه إضافتي للمجموعات" to groupsPrivacy
        }
        val options = listOf(
            "الكل" to "يظهر لجميع المستخدمين",
            "جهات اتصالي" to "يظهر لأصدقائك فقط",
            "لا أحد" to "مخفي عن الجميع"
        )
        AlertDialog(
            onDismissRequest = { showPrivacyDialogKey = null },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showPrivacyDialogKey = null }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text(titleText, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { (value, desc) ->
                        val selected = currentVal == value
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) tokens.primarySoft else Color.Transparent)
                                .border(1.dp, if (selected) tokens.primary else tokens.border, RoundedCornerShape(14.dp))
                                .clickable {
                                    when (key) {
                                        "last_seen" -> { lastSeenPrivacy = value; AppSettingsManager.setLastSeen(context, value) }
                                        "profile_photo" -> { profilePhotoPrivacy = value; AppSettingsManager.setProfilePhoto(context, value) }
                                        "about" -> { aboutPrivacy = value; AppSettingsManager.setAboutPrivacy(context, value) }
                                        "status" -> { statusPrivacy = value; AppSettingsManager.setStatusPrivacy(context, value) }
                                        else -> { groupsPrivacy = value; AppSettingsManager.setGroupsPrivacy(context, value) }
                                    }
                                    showPrivacyDialogKey = null
                                    Toast.makeText(context, "تم التحديث إلى: $value", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(value, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = tokens.textPrimary)
                                Text(desc, fontFamily = TajawalFontFamily, fontSize = 11.5.sp, color = tokens.textSecondary)
                            }
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    when (key) {
                                        "last_seen" -> { lastSeenPrivacy = value; AppSettingsManager.setLastSeen(context, value) }
                                        "profile_photo" -> { profilePhotoPrivacy = value; AppSettingsManager.setProfilePhoto(context, value) }
                                        "about" -> { aboutPrivacy = value; AppSettingsManager.setAboutPrivacy(context, value) }
                                        "status" -> { statusPrivacy = value; AppSettingsManager.setStatusPrivacy(context, value) }
                                        else -> { groupsPrivacy = value; AppSettingsManager.setGroupsPrivacy(context, value) }
                                    }
                                    showPrivacyDialogKey = null
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 5. Tone Picker Dialog with Live Sound Preview
    if (showTonePickerSheet != null) {
        val target = showTonePickerSheet!!
        DisposableEffect(target) {
            onDispose { AppSettingsManager.stopTonePreview() }
        }
        AlertDialog(
            onDismissRequest = {
                AppSettingsManager.stopTonePreview()
                showTonePickerSheet = null
            },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = {
                    AppSettingsManager.stopTonePreview()
                    showTonePickerSheet = null
                }) {
                    Text("تم", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text(
                    when (target) {
                        "message" -> "نغمة الرسائل الفردية"
                        "group" -> "نغمة المجموعات"
                        else -> "نغمة رنين المكالمات"
                    },
                    fontFamily = TajawalFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(APP_TONES_LIST) { toneName ->
                        val isSelected = when (target) {
                            "message" -> messageTone == toneName
                            "group" -> groupTone == toneName
                            else -> callRingtone == toneName
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) tokens.primarySoft else Color.Transparent)
                                .clickable {
                                    when (target) {
                                        "message" -> { messageTone = toneName; AppSettingsManager.setMessageTone(context, toneName) }
                                        "group" -> { groupTone = toneName; AppSettingsManager.setGroupTone(context, toneName) }
                                        else -> { callRingtone = toneName; AppSettingsManager.setCallRingtone(context, toneName) }
                                    }
                                    AppSettingsManager.playTonePreview(context, toneName)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    when (target) {
                                        "message" -> { messageTone = toneName; AppSettingsManager.setMessageTone(context, toneName) }
                                        "group" -> { groupTone = toneName; AppSettingsManager.setGroupTone(context, toneName) }
                                        else -> { callRingtone = toneName; AppSettingsManager.setCallRingtone(context, toneName) }
                                    }
                                    AppSettingsManager.playTonePreview(context, toneName)
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                toneName,
                                fontFamily = TajawalFontFamily,
                                fontSize = 14.sp,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (!toneName.contains("صامت")) {
                                IconButton(
                                    onClick = { AppSettingsManager.playTonePreview(context, toneName) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "معاينة", tint = tokens.primary)
                                }
                            }
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 6. Vibration Pattern Dialog (Real Arabic values synced with AppSettingsManager.vibrate)
    if (showVibrateDialog) {
        val patterns = listOf(
            "افتراضي" to "اهتزاز قياسي متوازن (350ms)",
            "قصير" to "نبضة سريعة وخفيفة (150ms)",
            "طويل" to "اهتزاز ممتد واضح (600ms)",
            "إيقاف" to "بدون اهتزاز عند التنبيهات"
        )
        AlertDialog(
            onDismissRequest = { showVibrateDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showVibrateDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text("نمط الاهتزاز", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    patterns.forEach { (pat, desc) ->
                        val selected = messageVibrate == pat
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) tokens.primarySoft else Color.Transparent)
                                .border(1.dp, if (selected) tokens.primary else tokens.border, RoundedCornerShape(14.dp))
                                .clickable {
                                    messageVibrate = pat
                                    AppSettingsManager.setMessageVibrate(context, pat)
                                    Toast.makeText(context, "تم تعيين الاهتزاز: $pat", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pat, fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = tokens.textPrimary)
                                Text(desc, fontFamily = TajawalFontFamily, fontSize = 11.5.sp, color = tokens.textSecondary)
                            }
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    messageVibrate = pat
                                    AppSettingsManager.setMessageVibrate(context, pat)
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 7. Storage Details Dialog (Real Breakdown + Working Cache Cleaner)
    if (showStorageDetailsDialog) {
        val totalAppMb = (storageUsage.totalCacheMb + storageUsage.totalFilesMb).coerceAtLeast(0.1f)
        val cacheFraction = (storageUsage.totalCacheMb / totalAppMb).coerceIn(0f, 1f)
        val filesFraction = (storageUsage.totalFilesMb / totalAppMb).coerceIn(0f, 1f)
        AlertDialog(
            onDismissRequest = { showStorageDetailsDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) { AppSettingsManager.clearCache(context) }
                            storageUsage = withContext(Dispatchers.IO) { AppSettingsManager.getStorageDetails(context) }
                            Toast.makeText(
                                context,
                                String.format(Locale.US, "تم تحرير %.1f MB من الذاكرة المؤقتة", freed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تنظيف المؤقتة", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStorageDetailsDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("تحليل مساحة التخزين", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StorageBarRow(
                        label = "الذاكرة المؤقتة (Cache)",
                        valueText = String.format(Locale.US, "%.1f MB", storageUsage.totalCacheMb),
                        fraction = cacheFraction,
                        barColor = tokens.primary
                    )
                    StorageBarRow(
                        label = "ملفات التطبيق والنسخ الاحتياطية",
                        valueText = String.format(Locale.US, "%.1f MB", storageUsage.totalFilesMb),
                        fraction = filesFraction,
                        barColor = tokens.primaryLight
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.primarySoft,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("المساحة المتاحة بالجهاز", fontFamily = TajawalFontFamily, fontSize = 12.5.sp, color = tokens.textPrimary)
                            Text(
                                String.format(Locale.US, "%.1f GB", storageUsage.availableGb),
                                fontFamily = TajawalFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = tokens.primaryDark,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 8. Media Auto-Download Dialog
    if (showMediaAutoDownloadDialog) {
        AlertDialog(
            onDismissRequest = { showMediaAutoDownloadDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showMediaAutoDownloadDialog = false }) {
                    Text("تم", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                }
            },
            title = {
                Text("التنزيل التلقائي للوسائط", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSwitchSubItem(
                        title = "التنزيل عبر شبكة Wi-Fi",
                        icon = Icons.Default.Wifi,
                        checked = autoDlWifi,
                        onCheckedChange = { autoDlWifi = it; AppSettingsManager.setAutoDlWifi(context, it) }
                    )
                    SettingsSwitchSubItem(
                        title = "التنزيل عبر بيانات الجوال",
                        icon = Icons.Default.SignalCellularAlt,
                        checked = autoDlData,
                        onCheckedChange = { autoDlData = it; AppSettingsManager.setAutoDlData(context, it) }
                    )
                    SettingsSwitchSubItem(
                        title = "تشغيل الفيديو تلقائياً",
                        icon = Icons.Default.PlayCircleOutline,
                        checked = autoPlayVideo,
                        onCheckedChange = { autoPlayVideo = it; AppSettingsManager.setAutoPlayVideo(context, it) }
                    )
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 9. Language Dialog (accurate ISO code mapping for all 8 languages)
    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("لغة التطبيق", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(APP_LANGUAGES_OPTIONS) { (label, code) ->
                        val selected = appLanguage == code || appLanguage == label
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) tokens.primarySoft else Color.Transparent)
                                .clickable {
                                    appLanguage = code
                                    AppSettingsManager.setLanguage(context, code)
                                    showLanguageDialog = false
                                    Toast.makeText(context, "تم حفظ اللغة: $label", Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    appLanguage = code
                                    AppSettingsManager.setLanguage(context, code)
                                    showLanguageDialog = false
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = tokens.primary)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(label, fontFamily = TajawalFontFamily, fontSize = 13.5.sp, color = tokens.textPrimary)
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 10. Export Account Data Dialog (Real JSON + Share + Copy)
    if (showExportDataDialog) {
        AlertDialog(
            onDismissRequest = { showExportDataDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    val exportDir = File(context.filesDir, "exports")
                                    if (!exportDir.exists()) exportDir.mkdirs()
                                    File(exportDir, "account_report.json").writeText(exportedJsonText, Charsets.UTF_8)
                                }
                            }
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "تقرير بيانات حساب $appName")
                                putExtra(Intent.EXTRA_TEXT, exportedJsonText)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(shareIntent, "مشاركة تقرير الحساب"))
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("مشاركة التقرير", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("account_json", exportedJsonText))
                    Toast.makeText(context, "تم نسخ التقرير للحافظة", Toast.LENGTH_SHORT).show()
                }) {
                    Text("نسخ JSON", fontFamily = TajawalFontFamily, color = tokens.primary)
                }
            },
            title = {
                Text("تقرير بيانات الحساب", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tokens.surfaceVariant,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                ) {
                    LazyColumn(modifier = Modifier.padding(10.dp)) {
                        item {
                            Text(
                                text = exportedJsonText,
                                fontSize = 11.sp,
                                color = tokens.textPrimary
                            )
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 11. Two-Step PIN & App Lock Dialog (with real validation & disable)
    if (showTwoStepDialog) {
        var tempPin by remember { mutableStateOf(twoStepPin) }
        var pinError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showTwoStepDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        if (tempPin.length in 4..6 && tempPin.all { it.isDigit() }) {
                            twoStepPin = tempPin
                            AppSettingsManager.setTwoStepPin(context, tempPin)
                            appLock = true
                            AppSettingsManager.setAppLock(context, true)
                            showTwoStepDialog = false
                            Toast.makeText(context, "تم حفظ الرمز وتفعيل قفل التطبيق", Toast.LENGTH_SHORT).show()
                        } else {
                            pinError = "أدخل أرقاماً فقط (من 4 إلى 6 أرقام)"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حفظ وتفعيل", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                Row {
                    if (twoStepPin.isNotEmpty()) {
                        TextButton(onClick = {
                            twoStepPin = ""
                            appLock = false
                            AppSettingsManager.setTwoStepPin(context, "")
                            AppSettingsManager.setAppLock(context, false)
                            showTwoStepDialog = false
                            Toast.makeText(context, "تم إزالة الرمز وإيقاف القفل", Toast.LENGTH_SHORT).show()
                        }) {
                            Text("إزالة الرمز", fontFamily = TajawalFontFamily, color = Color(0xFFDC2626))
                        }
                    }
                    TextButton(onClick = { showTwoStepDialog = false }) {
                        Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                    }
                }
            },
            title = {
                Text("قفل التطبيق والتحقق بخطوتين", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "أدخل رمز PIN من 4 إلى 6 أرقام لقفل التطبيق عند فتحه:",
                        fontFamily = TajawalFontFamily,
                        fontSize = 13.sp,
                        color = tokens.textSecondary
                    )
                    OutlinedTextField(
                        value = tempPin,
                        onValueChange = {
                            if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                                tempPin = it
                                pinError = null
                            }
                        },
                        label = { Text("رمز PIN", fontFamily = TajawalFontFamily) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = tokens.textPrimary,
                            unfocusedTextColor = tokens.textPrimary,
                            focusedBorderColor = tokens.primary,
                            unfocusedBorderColor = tokens.border,
                            cursorColor = tokens.primary
                        )
                    )
                    if (pinError != null) {
                        Text(pinError.orEmpty(), fontFamily = TajawalFontFamily, fontSize = 11.5.sp, color = Color(0xFFDC2626))
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 12. Change Phone Dialog (persists to AppSettingsManager!)
    if (showChangePhoneDialog) {
        var newPhone by remember { mutableStateOf(userPhone) }
        AlertDialog(
            onDismissRequest = { showChangePhoneDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = newPhone.trim()
                        if (cleaned.length >= 4) {
                            userPhone = cleaned
                            AppSettingsManager.setUserPhone(context, cleaned)
                            showChangePhoneDialog = false
                            Toast.makeText(context, "تم حفظ رقم الهاتف / المعرّف: $cleaned", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "أدخل رقماً أو معرّفاً صحيحاً", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حفظ", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showChangePhoneDialog = false }) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("تغيير رقم الهاتف أو المعرّف", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "سيتم تحديث رقم الهاتف أو وسيلة التواصل المحفوظة لحسابك:",
                        fontFamily = TajawalFontFamily,
                        fontSize = 13.sp,
                        color = tokens.textSecondary
                    )
                    OutlinedTextField(
                        value = newPhone,
                        onValueChange = { newPhone = it },
                        label = { Text("رقم الهاتف الجديد", fontFamily = TajawalFontFamily) },
                        placeholder = { Text("+964 7XX XXX XXXX", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = tokens.textPrimary,
                            unfocusedTextColor = tokens.textPrimary,
                            focusedBorderColor = tokens.primary,
                            unfocusedBorderColor = tokens.border
                        )
                    )
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 13. Delete Account Dialog (real local cleanup + optional admin delete endpoint)
    if (showDeleteAccountDialog) {
        var isDeleting by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showDeleteAccountDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        isDeleting = true
                        val uname = accountUsername
                        val finishLocalWipe = {
                            AppSettingsManager.clearCache(context)
                            AppSettingsManager.resetAccountData(context)
                            CloudflareClient.clearAuthToken(context)
                            isDeleting = false
                            showDeleteAccountDialog = false
                            Toast.makeText(context, "تم حذف الجلسة والبيانات المحلية بنجاح", Toast.LENGTH_LONG).show()
                            val intent = Intent(context, AuthActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            }
                            context.startActivity(intent)
                        }
                        if (uname.isNotBlank() && AppSettingsManager.isCurrentUserAdminOrManager(context)) {
                            CloudflareClient.deleteUser(context, uname) { finishLocalWipe() }
                        } else {
                            finishLocalWipe()
                        }
                    },
                    enabled = !isDeleting,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (isDeleting) "جارٍ المسح..." else "تأكيد الحذف", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }, enabled = !isDeleting) {
                    Text("تراجع", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("حذف الحساب والبيانات", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = Color(0xFFEF4444))
            },
            text = {
                Text(
                    "سيتم مسح إعداداتك المحلية والذاكرة المؤقتة وتسجيل الخروج نهائياً من هذا الجهاز.",
                    fontFamily = TajawalFontFamily,
                    fontSize = 13.sp,
                    color = tokens.textSecondary
                )
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 14. Real Live Permissions Manager Dialog
    if (showPermissionsDialog) {
        val perms = remember(permissionsRefreshTick) { AppSettingsManager.getPermissionsList() }
        val missingRuntime = perms.mapNotNull { item ->
            if (item.manifestPermission != null && !AppSettingsManager.isPermissionGranted(context, item)) {
                item.manifestPermission
            } else null
        }
        AlertDialog(
            onDismissRequest = { showPermissionsDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (missingRuntime.isNotEmpty()) {
                        Button(
                            onClick = { permissionLauncher.launch(missingRuntime.toTypedArray()) },
                            colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("منح المفقودة", fontFamily = TajawalFontFamily, color = Color.White)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            AppSettingsManager.openAppSettings(context)
                            showPermissionsDialog = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tokens.borderStrong)
                    ) {
                        Text("إعدادات النظام", fontFamily = TajawalFontFamily, color = tokens.primary)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionsDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("أذونات التطبيق المباشرة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    perms.forEach { item ->
                        val granted = AppSettingsManager.isPermissionGranted(context, item)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(tokens.surfaceVariant.copy(alpha = 0.65f))
                                .border(1.dp, tokens.border, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.nameAr,
                                fontFamily = TajawalFontFamily,
                                fontSize = 12.sp,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (granted) Color(0xFFDCFCE7) else Color(0xFFFEE2E2)
                            ) {
                                Text(
                                    text = if (granted) "مسموح" else "مرفوض",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = if (granted) Color(0xFF15803D) else Color(0xFFDC2626),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 15. Profile Edit Dialog (Separate Email, Country-Code Phone without leading zero, Locked Auto Geo-Location)
    if (showProfileEditDialog) {
        val currentUserId = currentUser?.id?.ifBlank { currentUser?.username.orEmpty() }.orEmpty().ifBlank { "default" }
        val remainingNameChanges = remember(showProfileEditDialog, currentUserId) {
            AppSettingsManager.getRemainingNameChangesThisMonth(context, currentUserId)
        }
        val canEditName = remainingNameChanges > 0

        val initialParsedPhone = remember(showProfileEditDialog, userPhone, autoGeoInfo?.countryCode) {
            parsePhoneWithCountry(userPhone, fallbackIso = autoGeoInfo?.countryCode?.ifBlank { "IQ" } ?: "IQ")
        }

        var tempName by remember { mutableStateOf(userName) }
        var tempUsername by remember { mutableStateOf(accountUsername) }
        var tempEmail by remember { mutableStateOf(userEmail) }
        var selectedPhoneCountry by remember { mutableStateOf(initialParsedPhone.first) }
        var tempPhoneDigits by remember { mutableStateOf(initialParsedPhone.second) }
        var showCountryPicker by remember { mutableStateOf(false) }
        var tempStatus by remember { mutableStateOf(userStatus) }
        var selectedAvatarUri by remember { mutableStateOf<Uri?>(null) }
        var isSavingProfile by remember { mutableStateOf(false) }

        LaunchedEffect(showProfileEditDialog) {
            AutoGeoLocationManager.detectAndSyncAutoLocation(context, force = false)
        }

        if (showCountryPicker) {
            CountryCodePickerDialog(
                selectedCountry = selectedPhoneCountry,
                onSelect = { chosen ->
                    selectedPhoneCountry = chosen
                    showCountryPicker = false
                },
                onDismiss = { showCountryPicker = false }
            )
        }

        // Change password section state
        var showPasswordSection by remember { mutableStateOf(false) }
        var oldPassword by remember { mutableStateOf("") }
        var newPassword by remember { mutableStateOf("") }
        var confirmNewPassword by remember { mutableStateOf("") }
        var showOldPass by remember { mutableStateOf(false) }
        var showNewPass by remember { mutableStateOf(false) }
        var isChangingPassword by remember { mutableStateOf(false) }

        val profilePhotoPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri: Uri? -> if (uri != null) selectedAvatarUri = uri }

        val cleanLocalDigits = stripLeadingZeros(tempPhoneDigits)
        val combinedPhoneE164 = if (cleanLocalDigits.isNotBlank()) "${selectedPhoneCountry.dialCode}$cleanLocalDigits" else ""

        AlertDialog(
            onDismissRequest = { if (!isSavingProfile && !isChangingPassword) showProfileEditDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedName = tempName.trim()
                        val trimmedUsername = tempUsername.trim().removePrefix("@")
                        val trimmedEmail = tempEmail.trim()
                        val trimmedStatus = tempStatus.trim()
                        val nameChanged = trimmedName != userName.trim()

                        if (trimmedName.isBlank()) {
                            Toast.makeText(context, "يرجى إدخال الاسم الكامل", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (trimmedEmail.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
                            Toast.makeText(context, "يرجى إدخال بريد إلكتروني صحيح", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (nameChanged && !AppSettingsManager.canChangeNameThisMonth(context, currentUserId)) {
                            Toast.makeText(
                                context,
                                "وصلت إلى الحد الأقصى لتغيير الاسم (${AppSettingsManager.MAX_NAME_CHANGES_PER_MONTH} مرات في الشهر)",
                                Toast.LENGTH_LONG
                            ).show()
                            return@Button
                        }

                        isSavingProfile = true
                        scope.launch(Dispatchers.IO) {
                            var finalAvatarUrl = userAvatar
                            if (selectedAvatarUri != null) {
                                try {
                                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    context.contentResolver.openInputStream(selectedAvatarUri!!)?.use {
                                        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                                    }
                                    var sample = 1
                                    while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                                        sample *= 2
                                    }
                                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                                    val bmp = context.contentResolver.openInputStream(selectedAvatarUri!!)?.use {
                                        android.graphics.BitmapFactory.decodeStream(it, null, opts)
                                    }
                                    val bytes = if (bmp != null) {
                                        val baos = java.io.ByteArrayOutputStream()
                                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, baos)
                                        bmp.recycle()
                                        baos.toByteArray()
                                    } else {
                                        context.contentResolver.openInputStream(selectedAvatarUri!!)?.use { it.readBytes() }
                                    }
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        val filename = "avatar_${currentUser?.username ?: "user"}_${System.currentTimeMillis()}.jpg"
                                        val latch = java.util.concurrent.CountDownLatch(1)
                                        CloudflareClient.uploadAvatar(context, bytes, filename) { success, r2Url ->
                                            if (success && !r2Url.isNullOrEmpty()) finalAvatarUrl = r2Url
                                            latch.countDown()
                                        }
                                        latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
                                    }
                                } catch (_: Exception) {}
                            }
                            withContext(Dispatchers.Main) {
                                if (nameChanged) {
                                    AppSettingsManager.recordNameChange(context, currentUserId)
                                }
                                val latestGeo = AutoGeoLocationManager.currentGeoState.value
                                userName = trimmedName
                                userStatus = trimmedStatus
                                userPhone = combinedPhoneE164
                                userEmail = trimmedEmail
                                userAvatar = finalAvatarUrl
                                AppSettingsManager.setUserName(context, trimmedName)
                                AppSettingsManager.setUserStatus(context, trimmedStatus)
                                AppSettingsManager.setUserPhone(context, combinedPhoneE164)
                                AppSettingsManager.setUserEmail(context, trimmedEmail)
                                AppSettingsManager.setUserAvatar(context, finalAvatarUrl)
                                currentUser?.let { curr ->
                                    val updatedProfile = curr.copy(
                                        fullName = trimmedName,
                                        username = trimmedUsername.ifBlank { curr.username },
                                        email = trimmedEmail.ifBlank { curr.email },
                                        phone = combinedPhoneE164,
                                        avatar = finalAvatarUrl,
                                        countryCode = latestGeo?.countryCode ?: curr.countryCode,
                                        countryName = latestGeo?.countryName ?: curr.countryName,
                                        countryFlag = latestGeo?.flagEmoji ?: curr.countryFlag,
                                        geoCity = latestGeo?.city ?: curr.geoCity
                                    )
                                    currentUser = updatedProfile
                                    UserManager.saveCurrentUserProfile(context, updatedProfile)
                                    CloudflareClient.updateMyProfile(
                                        context = context,
                                        displayName = trimmedName,
                                        avatarUrl = finalAvatarUrl,
                                        username = trimmedUsername.ifBlank { null },
                                        phone = combinedPhoneE164,
                                        email = trimmedEmail.ifBlank { null },
                                        bio = trimmedStatus,
                                        location = latestGeo?.formattedDisplay,
                                        countryCode = latestGeo?.countryCode,
                                        countryName = latestGeo?.countryName,
                                        countryFlag = latestGeo?.flagEmoji,
                                        geoCity = latestGeo?.city
                                    ) { ok, serverProfile ->
                                        if (ok && serverProfile != null) {
                                            currentUser = serverProfile
                                        }
                                    }
                                }
                                isSavingProfile = false
                                showProfileEditDialog = false
                                val remainingAfter = AppSettingsManager.getRemainingNameChangesThisMonth(context, currentUserId)
                                val msg = if (nameChanged) {
                                    "تم حفظ التغييرات • المتبقي لتغيير الاسم هذا الشهر: $remainingAfter من ${AppSettingsManager.MAX_NAME_CHANGES_PER_MONTH}"
                                } else {
                                    "تم حفظ الملف الشخصي بنجاح"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    enabled = !isSavingProfile && !isChangingPassword,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isSavingProfile) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("جارٍ الحفظ...", fontFamily = TajawalFontFamily, color = Color.White)
                    } else {
                        Text("حفظ التغييرات", fontFamily = TajawalFontFamily, color = Color.White)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showProfileEditDialog = false },
                    enabled = !isSavingProfile && !isChangingPassword
                ) {
                    Text("إلغاء", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            },
            title = {
                Text("تعديل الملف الشخصي", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(tokens.primarySoft)
                            .border(2.dp, tokens.primary, CircleShape)
                            .clickable { profilePhotoPicker.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selectedAvatarUri != null) {
                            AsyncImage(model = selectedAvatarUri, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else if (userAvatar.isNotEmpty()) {
                            AsyncImage(model = userAvatar, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null, tint = tokens.primary, modifier = Modifier.size(30.dp))
                        }
                    }

                    // Full name + monthly quota indicator
                    OutlinedTextField(
                        value = tempName,
                        onValueChange = { if (canEditName) tempName = it },
                        enabled = canEditName,
                        label = { Text("الاسم الكامل", fontFamily = TajawalFontFamily) },
                        supportingText = {
                            Text(
                                text = if (canEditName) {
                                    "المتبقي لتغيير الاسم هذا الشهر: $remainingNameChanges من ${AppSettingsManager.MAX_NAME_CHANGES_PER_MONTH}"
                                } else {
                                    "تم استنفاد الحد الشهري لتغيير الاسم (${AppSettingsManager.MAX_NAME_CHANGES_PER_MONTH} من ${AppSettingsManager.MAX_NAME_CHANGES_PER_MONTH})"
                                },
                                fontFamily = TajawalFontFamily,
                                fontSize = 11.sp,
                                color = if (canEditName) tokens.primaryDark else Color(0xFFDC2626)
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    OutlinedTextField(
                        value = tempUsername,
                        onValueChange = { tempUsername = it },
                        label = { Text("اسم المستخدم (@)", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    // Dedicated Email Field (completely separate from phone number!)
                    OutlinedTextField(
                        value = tempEmail,
                        onValueChange = { tempEmail = it },
                        label = { Text("البريد الإلكتروني", fontFamily = TajawalFontFamily) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, tint = tokens.primary, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    // Dedicated Phone Number Field with Country Dial Code Picker & Auto-strip leading zero
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "رقم الهاتف (بدون صفر في البداية)",
                            fontFamily = TajawalFontFamily,
                            fontSize = 12.sp,
                            color = tokens.textSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Compact Country Code Picker Box
                                Surface(
                                    onClick = { showCountryPicker = true },
                                    shape = RoundedCornerShape(14.dp),
                                    color = tokens.primarySoft,
                                    border = BorderStroke(1.2.dp, tokens.borderStrong),
                                    modifier = Modifier.height(56.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(text = selectedPhoneCountry.flag, fontSize = 18.sp)
                                        Text(
                                            text = selectedPhoneCountry.dialCode,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = tokens.primaryDark
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = "اختر مفتاح الدولة",
                                            tint = tokens.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                // Phone digits field (auto-strips leading zero)
                                OutlinedTextField(
                                    value = tempPhoneDigits,
                                    onValueChange = { input ->
                                        if (input.trim().startsWith("+") || input.trim().startsWith("00")) {
                                            val parsed = parsePhoneWithCountry(input, selectedPhoneCountry.iso)
                                            selectedPhoneCountry = parsed.first
                                            tempPhoneDigits = parsed.second
                                        } else {
                                            tempPhoneDigits = stripLeadingZeros(input).take(15)
                                        }
                                    },
                                    placeholder = { Text("7701234567", fontSize = 13.5.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                            }
                        }
                        if (combinedPhoneE164.isNotBlank()) {
                            Text(
                                text = "الرقم الكامل: $combinedPhoneE164",
                                fontFamily = TajawalFontFamily,
                                fontSize = 11.sp,
                                color = tokens.primaryDark,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }

                    // Automatic Read-Only Geographic Location Card (Country + Flag, NOT manually editable!)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.primarySoft.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, tokens.borderStrong),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = null,
                                    tint = tokens.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "الموقع الجغرافي (تلقائي ومقفول)",
                                        fontFamily = TajawalFontFamily,
                                        fontSize = 11.sp,
                                        color = tokens.textSecondary
                                    )
                                    Text(
                                        text = if (resolvedAutoGeoDisplay.isNotBlank()) resolvedAutoGeoDisplay else if (isDetectingGeo) "جارٍ تحديد الموقع تلقائياً..." else "لم يُحدد الموقع بعد",
                                        fontFamily = TajawalFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                        color = tokens.textPrimary
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "مقفول",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                IconButton(
                                    onClick = { AutoGeoLocationManager.detectAndSyncAutoLocation(context, force = true) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    if (isDetectingGeo) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = tokens.primary)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "تحديث تلقائي",
                                            tint = tokens.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = tempStatus,
                        onValueChange = { tempStatus = it },
                        label = { Text("النبذة / الحالة", fontFamily = TajawalFontFamily) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    // Collapsible Change Password Section
                    Surface(
                        onClick = { showPasswordSection = !showPasswordSection },
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.primarySoft.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, tokens.borderStrong),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = tokens.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "تغيير كلمة المرور",
                                    fontFamily = TajawalFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    color = tokens.textPrimary
                                )
                            }
                            Icon(
                                imageVector = if (showPasswordSection) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = tokens.primary
                            )
                        }
                    }

                    AnimatedVisibility(visible = showPasswordSection) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(tokens.surfaceVariant.copy(alpha = 0.55f))
                                .border(1.dp, tokens.border, RoundedCornerShape(14.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "لأمان حسابك، يجب إدخال كلمة المرور الحالية قبل تعيين كلمة مرور جديدة.",
                                fontFamily = TajawalFontFamily,
                                fontSize = 11.5.sp,
                                color = tokens.textSecondary
                            )
                            OutlinedTextField(
                                value = oldPassword,
                                onValueChange = { oldPassword = it },
                                label = { Text("كلمة المرور الحالية", fontFamily = TajawalFontFamily) },
                                singleLine = true,
                                visualTransformation = if (showOldPass) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showOldPass = !showOldPass }) {
                                        Icon(
                                            imageVector = if (showOldPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = null,
                                            tint = tokens.primary
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            )
                            OutlinedTextField(
                                value = newPassword,
                                onValueChange = { newPassword = it },
                                label = { Text("كلمة المرور الجديدة (6 أحرف فأكثر)", fontFamily = TajawalFontFamily) },
                                singleLine = true,
                                visualTransformation = if (showNewPass) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showNewPass = !showNewPass }) {
                                        Icon(
                                            imageVector = if (showNewPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = null,
                                            tint = tokens.primary
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            )
                            OutlinedTextField(
                                value = confirmNewPassword,
                                onValueChange = { confirmNewPassword = it },
                                label = { Text("تأكيد كلمة المرور الجديدة", fontFamily = TajawalFontFamily) },
                                singleLine = true,
                                visualTransformation = if (showNewPass) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            )
                            Button(
                                onClick = {
                                    when {
                                        oldPassword.isBlank() -> Toast.makeText(context, "يجب إدخال كلمة المرور الحالية أولاً", Toast.LENGTH_SHORT).show()
                                        newPassword.length < 6 -> Toast.makeText(context, "كلمة المرور الجديدة يجب أن تكون 6 أحرف على الأقل", Toast.LENGTH_SHORT).show()
                                        newPassword != confirmNewPassword -> Toast.makeText(context, "تأكيد كلمة المرور الجديدة غير مطابق", Toast.LENGTH_SHORT).show()
                                        newPassword == oldPassword -> Toast.makeText(context, "كلمة المرور الجديدة مطابقة للحالية", Toast.LENGTH_SHORT).show()
                                        else -> {
                                            isChangingPassword = true
                                            CloudflareClient.changeMyPassword(context, oldPassword, newPassword) { ok, msg ->
                                                isChangingPassword = false
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                if (ok) {
                                                    oldPassword = ""
                                                    newPassword = ""
                                                    confirmNewPassword = ""
                                                    showPasswordSection = false
                                                }
                                            }
                                        }
                                    }
                                },
                                enabled = !isChangingPassword && !isSavingProfile,
                                colors = ButtonDefaults.buttonColors(containerColor = tokens.primaryDark),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isChangingPassword) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("جارٍ التحقق...", fontFamily = TajawalFontFamily, color = Color.White)
                                } else {
                                    Text("تحديث كلمة المرور", fontFamily = TajawalFontFamily, color = Color.White)
                                }
                            }
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 16. About Dialog
    if (showAppAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAppAboutDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            confirmButton = {
                Button(
                    onClick = { showAppAboutDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            title = {
                Text("معلومات التطبيق", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AlMahallaHeroLogo(size = 82.dp)
                    Text(appName, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, fontFamily = TajawalFontFamily, color = tokens.textPrimary)
                    Surface(
                        color = tokens.primarySoft,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, tokens.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("الإصدار: v$appVersionName", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.primaryDark, fontSize = 13.5.sp)
                            Text("رقم البناء: $appVersionCode", fontFamily = TajawalFontFamily, color = tokens.textPrimary, fontSize = 13.sp)
                            Text("الحزمة: ${context.packageName}", color = tokens.textSecondary, fontSize = 12.sp)
                        }
                    }
                }
            },
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(22.dp)
        )
    }

    // 17. Share Account QR Code Dialog (Real ZXing QR + Scan Friend QR)
    if (showShareAccountDialog) {
        val shareHandle = accountUsername.ifBlank { userName }
        val shareUserId = currentUser?.id.orEmpty()
        val qrPayload = remember(shareHandle, shareUserId) {
            generateAccountQrPayload(shareHandle, shareUserId)
        }
        AlertDialog(
            onDismissRequest = { showShareAccountDialog = false },
            properties = DialogProperties(securePolicy = AppSettingsManager.composeSecurePolicy()),
            containerColor = tokens.dialogContainer,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text("باركود الحساب والإضافة", fontFamily = TajawalFontFamily, fontWeight = FontWeight.Bold, color = tokens.textPrimary)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(userName, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = TajawalFontFamily, color = tokens.textPrimary)
                    if (resolvedAutoGeoDisplay.isNotBlank()) {
                        Text(
                            text = resolvedAutoGeoDisplay,
                            fontSize = 12.sp,
                            fontFamily = TajawalFontFamily,
                            color = tokens.textSecondary
                        )
                    }
                    AccountQrCodeCard(
                        username = shareHandle,
                        userId = shareUserId,
                        displayName = userName,
                        sizeDp = 196
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.primarySoft,
                        border = BorderStroke(1.dp, tokens.borderStrong)
                    ) {
                        Text(
                            text = "@$shareHandle",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = tokens.primaryDark,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "يمكن لأصدقائك مسح هذا الباركود لإضافتك مباشرة",
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textSecondary,
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(
                        onClick = {
                            showShareAccountDialog = false
                            showQrScannerDialog = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, tokens.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = tokens.primary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("مسح باركود صديق لإضافته", fontFamily = TajawalFontFamily, color = tokens.primary, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("username", shareHandle))
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "أضفني على تطبيق $appName عبر اليوزر: @$shareHandle\nأو افتح الرابط: $qrPayload")
                        }
                        runCatching { context.startActivity(Intent.createChooser(shareIntent, "مشاركة حسابك")) }
                        showShareAccountDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("نسخ ومشاركة", fontFamily = TajawalFontFamily, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareAccountDialog = false }) {
                    Text("إغلاق", fontFamily = TajawalFontFamily, color = tokens.textSecondary)
                }
            }
        )
    }

    if (showQrScannerDialog) {
        AccountQrScannerDialog(
            onDismiss = { showQrScannerDialog = false }
        )
    }
}

// =============================================================================
// Blue Glass Settings Components (unified with RoomsScreen visual language)
// =============================================================================

@Composable
private fun GlassActionPillButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(40.dp)
            .shadow(if (primary && tokens.isBlueGlass) 5.dp else 1.dp, shape, ambientColor = tokens.glow, spotColor = tokens.glow)
            .clip(shape)
            .background(
                if (primary) Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primary, tokens.primaryDark))
                else Brush.horizontalGradient(listOf(tokens.pillBg, tokens.surface))
            )
            .border(1.dp, if (primary) Color.White.copy(alpha = 0.5f) else tokens.border, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) Color.White else tokens.primary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = TajawalFontFamily,
                color = if (primary) Color.White else tokens.textPrimary
            )
        }
    }
}

@Composable
private fun StorageBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    barColor: Color
) {
    val tokens = appTokens()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontFamily = TajawalFontFamily, fontSize = 12.5.sp, color = tokens.textPrimary)
            Text(valueText, fontFamily = TajawalFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = barColor)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(tokens.primarySoft)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(barColor)
            )
        }
    }
}

@Composable
private fun SettingsDividerLine() {
    val tokens = appTokens()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(0.8.dp)
            .background(tokens.border.copy(alpha = 0.7f))
    )
}

@Composable
fun SettingsAccordionCard(
    id: String,
    title: String,
    icon: ImageVector,
    badgeText: String? = null,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val rotationState by animateFloatAsState(targetValue = if (isExpanded) 180f else 0f, label = "accordion_$id")
    val tokens = appTokens()

    BlueGlassSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        elevation = if (isExpanded) 8.dp else 5.dp,
        showCornerWave = isExpanded
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onToggle() }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .shadow(if (tokens.isBlueGlass) 4.dp else 1.dp, RoundedCornerShape(13.dp), ambientColor = tokens.glow, spotColor = tokens.glow)
                            .background(
                                if (tokens.isBlueGlass) Brush.linearGradient(listOf(tokens.primaryLight.copy(alpha = 0.25f), tokens.primarySoft))
                                else Brush.linearGradient(listOf(tokens.primarySoft, tokens.primarySoft)),
                                RoundedCornerShape(13.dp)
                            )
                            .border(1.dp, tokens.borderStrong.copy(alpha = 0.65f), RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = tokens.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!badgeText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = tokens.primarySoft,
                            border = BorderStroke(0.8.dp, tokens.borderStrong)
                        ) {
                            Text(
                                text = badgeText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = TajawalFontFamily,
                                color = tokens.primaryDark,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isExpanded) "طي" else "توسيع",
                        tint = tokens.primary,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(rotationState)
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 14.dp)
                ) {
                    SettingsDividerLine()
                    Spacer(modifier = Modifier.height(10.dp))
                    content()
                }
            }
        }
    }
}

@Composable
fun SettingsSubItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    titleColor: Color = Color.Unspecified,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    val resolvedTitleColor = if (titleColor == Color.Unspecified) tokens.textPrimary else titleColor
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.surfaceVariant.copy(alpha = 0.48f))
            .border(0.8.dp, tokens.border.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(
                            if (titleColor == Color(0xFFDC2626) || titleColor == Color(0xFFEF4444)) Color(0xFFFEE2E2)
                            else tokens.primarySoft,
                            RoundedCornerShape(10.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (titleColor == Color(0xFFDC2626) || titleColor == Color(0xFFEF4444)) titleColor else tokens.primary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = resolvedTitleColor
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (trailing != null) {
            trailing()
        } else {
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = "فتح",
                tint = tokens.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun SettingsSwitchSubItem(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = appTokens()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.surfaceVariant.copy(alpha = 0.48f))
            .border(0.8.dp, tokens.border.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(if (checked) tokens.primarySoft else tokens.pillBg, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (checked) tokens.primary else tokens.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = TajawalFontFamily,
                    color = tokens.textPrimary
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        fontFamily = TajawalFontFamily,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(6.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = tokens.primary,
                checkedBorderColor = tokens.primaryLight,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = tokens.borderStrong.copy(alpha = 0.75f),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}
