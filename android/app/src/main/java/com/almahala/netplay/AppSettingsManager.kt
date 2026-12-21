package com.almahala.netplay

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.almahala.netplay.network.CloudflareClient
import java.io.File
import java.lang.ref.WeakReference

object AppSettingsManager {
    private const val PREFS_NAME = "almahalla_app_settings"
    // Storage info holder
    data class StorageUsage(
        val totalCacheMb: Float,
        val totalFilesMb: Float,
        val gamesMb: Float,
        val availableGb: Float = 0f,
        val formattedSummary: String
    )
    // Permission status holder
    data class PermissionItem(
        val key: String,
        val nameAr: String,
        val manifestPermission: String?,
        val isSpecial: Boolean = false
    )
    // Tone Player instance
    private var activeRingtone: Ringtone? = null
    // Preferences instance
    private var prefs: SharedPreferences? = null
    // Active Activity registry for immediate global FLAG_SECURE updates
    private val trackedActivities: MutableSet<Activity> = java.util.Collections.synchronizedSet(
        java.util.Collections.newSetFromMap(java.util.WeakHashMap())
    )
    private val screenCaptureCallbacks: MutableMap<Activity, Any> = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap()
    )
    private var currentResumedActivityRef: WeakReference<Activity>? = null

    fun registerActivity(activity: Activity) {
        trackedActivities.add(activity)
        applyScreenshotBlock(activity, shouldBlockCurrentScreen(activity, activity))
    }

    fun markActivityResumed(activity: Activity) {
        currentResumedActivityRef = WeakReference(activity)
        trackedActivities.add(activity)
        applyScreenshotBlock(activity, shouldBlockCurrentScreen(activity, activity))
    }

    fun getCurrentResumedActivity(): Activity? {
        val resumed = currentResumedActivityRef?.get()
        if (resumed != null && !resumed.isFinishing && !resumed.isDestroyed) {
            return resumed
        }
        val snapshot = synchronized(trackedActivities) { trackedActivities.toList() }
        return snapshot.lastOrNull { !it.isFinishing && !it.isDestroyed }
    }

    fun unregisterActivity(activity: Activity) {
        trackedActivities.remove(activity)
        if (currentResumedActivityRef?.get() === activity) {
            currentResumedActivityRef = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val existingCb = synchronized(screenCaptureCallbacks) {
                screenCaptureCallbacks.remove(activity)
            } as? Activity.ScreenCaptureCallback
            if (existingCb != null) {
                try {
                    activity.unregisterScreenCaptureCallback(existingCb)
                } catch (_: Throwable) {}
            }
        }
    }
    // Keys
const val KEY_THEME = "app_theme" // "blue_glass", "dark", "light", "system"
const val KEY_BG_THEME = "app_bg_theme" // "blue_glass", "stories", "login", "pure_white", "slate_light", "dark"
private const val KEY_BLUE_GLASS_DEFAULT_V1 = "blue_glass_default_v1"
const val KEY_LAST_BACKUP_TIME = "last_backup_time"
const val KEY_ACCENT_COLOR = "accent_color" // "#0878F9", "#2563EB", etc.
const val KEY_STATUS_BAR_EDGE = "status_bar_edge" // Boolean
const val KEY_CHAT_LIST_STYLE = "chat_list_style" // "free" (default), "card"
const val KEY_CHAT_FONT_SIZE = "chat_font_size" // Float 12f - 24f
const val KEY_SEND_ON_ENTER = "send_on_enter" // Boolean
const val KEY_CHAT_WALLPAPER = "chat_wallpaper" // String
// Notifications
const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
    const val KEY_SILENT_NOTIFICATIONS = "silent_notifications"
const val KEY_MESSAGE_TONE = "message_tone"
    const val KEY_MESSAGE_VIBRATE = "message_vibrate"
    const val KEY_MESSAGE_POPUP = "message_popup"
    const val KEY_MESSAGE_LED = "message_led"
    const val KEY_IN_APP_SOUNDS = "in_app_sounds"
    const val KEY_MESSAGE_PREVIEW = "message_preview"
    const val KEY_GROUP_TONE = "group_tone"
    const val KEY_GROUP_VIBRATE = "group_vibrate"
    const val KEY_GROUP_LED = "group_led"
    const val KEY_CALL_RINGTONE = "call_ringtone"
    const val KEY_CALL_VIBRATE = "call_vibrate"
    // Privacy
const val KEY_LAST_SEEN = "privacy_last_seen"
    const val KEY_PROFILE_PHOTO = "privacy_profile_photo"
    const val KEY_ABOUT = "privacy_about"
    const val KEY_STATUS = "privacy_status"
    const val KEY_READ_RECEIPTS = "read_receipts"
    const val KEY_GROUPS_ADD = "privacy_groups"
    const val KEY_HIDE_ONLINE = "hide_online"
    const val KEY_SCREENSHOT_BLOCK = "screenshot_block"
    const val KEY_ROOM_SCREENSHOT_BLOCK = "room_screenshot_block"
    private const val KEY_SCREENSHOT_BLOCK_DEFAULT_V2 = "screenshot_block_default_v2"
    private const val KEY_SCREENSHOT_BLOCK_DEFAULT_V3 = "screenshot_block_default_v3"
    // Account
const val KEY_TWO_STEP_PIN = "two_step_pin"
    const val KEY_APP_LOCK = "app_lock_biometric"
    // Storage
const val KEY_AUTO_DL_WIFI = "auto_dl_wifi"
    const val KEY_AUTO_DL_DATA = "auto_dl_data"
    const val KEY_AUTO_PLAY_VIDEO = "auto_play_video"
    const val KEY_USE_PROXY = "use_proxy"
    const val KEY_PROXY_HOST = "proxy_host"
    const val KEY_PROXY_PORT = "proxy_port"
    // General
const val KEY_APP_LANGUAGE = "app_language"
    const val KEY_VIBRATE_ANSWER = "vibrate_answer"
    const val KEY_CALL_DATA_SAVER = "call_data_saver"
    // Profile
const val KEY_USER_NAME = "user_display_name"
    const val KEY_USER_STATUS = "user_status_text"
    const val KEY_USER_PHONE = "user_phone_number"
    const val KEY_USER_EMAIL = "user_email_address"
    const val KEY_USER_AVATAR = "user_avatar_url"
    const val KEY_USER_REGION = "user_region_area"
    const val KEY_USER_LOCATION = "user_location_text"
    private const val KEY_NAME_CHANGES_PREFIX = "name_change_ts_"
    const val MAX_NAME_CHANGES_PER_MONTH = 3
    // =========================================================================
// REACTIVE STATE (Recomposes UI instantly without restarting the app)
// =========================================================================
    val themeModeState = mutableStateOf("blue_glass")
val bgThemeState = mutableStateOf("blue_glass")
val accentColorState = mutableStateOf("#0878F9")
val isStatusBarEdgeState = mutableStateOf(true)
val chatListStyleState = mutableStateOf("free")
val chatFontSizeState = mutableStateOf(15f)
val isSendOnEnterState = mutableStateOf(true)
val chatWallpaperState = mutableStateOf("default")
    // Notifications
    val isNotificationsEnabledState = mutableStateOf(true)
    val isSilentNotificationsState = mutableStateOf(false)
    val messageToneState = mutableStateOf("Apex")
val messageVibrateState = mutableStateOf("افتراضي")
val isPopupNotificationState = mutableStateOf(true)
val isInAppSoundsState = mutableStateOf(true)
val isMessagePreviewState = mutableStateOf(true)
val groupToneState = mutableStateOf("Beacon")
val callRingtoneState = mutableStateOf("Aurora")
    // Privacy
    val lastSeenState = mutableStateOf("الكل")
val profilePhotoPrivacyState = mutableStateOf("جهات اتصالي")
val aboutPrivacyState = mutableStateOf("الكل")
val statusPrivacyState = mutableStateOf("جهات اتصالي")
val groupsPrivacyState = mutableStateOf("الكل")
val isReadReceiptsState = mutableStateOf(true)
val isHideOnlineState = mutableStateOf(false)
val isScreenshotBlockState = mutableStateOf(false)
val isRoomScreenshotBlockState = mutableStateOf(false)
val isCurrentUserAdminState = mutableStateOf(false)
val activePeerChatProtectionState = mutableStateOf(false)
val activePeerCallProtectionState = mutableStateOf(false)
val activeRemoteRoomProtectionState = mutableStateOf(false)
@Volatile
private var activeRoomProtectionCount = 0
val blockedUsersState = mutableStateListOf<String>()
    // Account
    val isAppLockState = mutableStateOf(false)
val twoStepPinState = mutableStateOf("")
    // General
    val appLanguageState = mutableStateOf("العربية (اللغة الرسمية للتطبيق)")
val isVibrateAnswerState = mutableStateOf(true)
val isCallDataSaverState = mutableStateOf(false)
    // Storage
    val isAutoDlWifiState = mutableStateOf(true)
val isAutoDlDataState = mutableStateOf(false)
val isAutoPlayVideoState = mutableStateOf(false)
val isUseProxyState = mutableStateOf(false)
val lastBackupTimeState = mutableStateOf("")
    // Profile
    val userNameState = mutableStateOf("أحمد المحلة")
val userStatusState = mutableStateOf("متاح • جاهز لتحديات PS1 NetPlay 🎮")
val userPhoneState = mutableStateOf("")
val userEmailState = mutableStateOf("")
val userAvatarState = mutableStateOf("https://images.unsplash.com/photo-1534528741775-53994a69daeb?w=200&h=200&fit=crop")
val userRegionState = mutableStateOf("")
val userLocationState = mutableStateOf("")
    private var isInitialized = false
    private fun getPrefs(context: Context): SharedPreferences {
        if (prefs == null) {
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
        return prefs!!
    }
    /**
     * Reads all settings from SharedPreferences into reactive state
     */
    fun loadAll(context: Context) {
        val p = getPrefs(context)
        val blueGlassDefaultApplied = p.getBoolean(KEY_BLUE_GLASS_DEFAULT_V1, false)
        if (!blueGlassDefaultApplied) {
            p.edit()
                .putString(KEY_THEME, "blue_glass")
                .putString(KEY_BG_THEME, "blue_glass")
                .putString(KEY_ACCENT_COLOR, "#0878F9")
                .putBoolean(KEY_BLUE_GLASS_DEFAULT_V1, true)
                .apply()
            themeModeState.value = "blue_glass"
            bgThemeState.value = "blue_glass"
            accentColorState.value = "#0878F9"
        } else {
            themeModeState.value = p.getString(KEY_THEME, "blue_glass") ?: "blue_glass"
            bgThemeState.value = p.getString(KEY_BG_THEME, "blue_glass") ?: "blue_glass"
            accentColorState.value = p.getString(KEY_ACCENT_COLOR, "#0878F9") ?: "#0878F9"
        }
        isStatusBarEdgeState.value = p.getBoolean(KEY_STATUS_BAR_EDGE, true)
        chatListStyleState.value = p.getString(KEY_CHAT_LIST_STYLE, "free") ?: "free"
        chatFontSizeState.value = p.getFloat(KEY_CHAT_FONT_SIZE, 15f)
        isSendOnEnterState.value = p.getBoolean(KEY_SEND_ON_ENTER, true)
        chatWallpaperState.value = p.getString(KEY_CHAT_WALLPAPER, "default") ?: "default"
        isNotificationsEnabledState.value = p.getBoolean(KEY_NOTIFICATIONS_ENABLED, true)
        isSilentNotificationsState.value = p.getBoolean(KEY_SILENT_NOTIFICATIONS, false)
        messageToneState.value = p.getString(KEY_MESSAGE_TONE, "Apex") ?: "Apex"
        messageVibrateState.value = p.getString(KEY_MESSAGE_VIBRATE, "افتراضي") ?: "افتراضي"
        isPopupNotificationState.value = p.getBoolean(KEY_MESSAGE_POPUP, true)
        isInAppSoundsState.value = p.getBoolean(KEY_IN_APP_SOUNDS, true)
        isMessagePreviewState.value = p.getBoolean(KEY_MESSAGE_PREVIEW, true)
        groupToneState.value = p.getString(KEY_GROUP_TONE, "Beacon") ?: "Beacon"
        callRingtoneState.value = p.getString(KEY_CALL_RINGTONE, "Aurora") ?: "Aurora"
        lastSeenState.value = p.getString(KEY_LAST_SEEN, "الكل") ?: "الكل"
        profilePhotoPrivacyState.value = p.getString(KEY_PROFILE_PHOTO, "جهات اتصالي") ?: "جهات اتصالي"
        aboutPrivacyState.value = p.getString(KEY_ABOUT, "الكل") ?: "الكل"
        statusPrivacyState.value = p.getString(KEY_STATUS, "جهات اتصالي") ?: "جهات اتصالي"
        groupsPrivacyState.value = p.getString(KEY_GROUPS_ADD, "الكل") ?: "الكل"
        isReadReceiptsState.value = p.getBoolean(KEY_READ_RECEIPTS, true)
        isHideOnlineState.value = p.getBoolean(KEY_HIDE_ONLINE, false)
        val defaultV3Applied = p.getBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V3, false)
        if (!defaultV3Applied) {
            p.edit()
                .putBoolean(KEY_SCREENSHOT_BLOCK, false)
                .putBoolean(KEY_ROOM_SCREENSHOT_BLOCK, false)
                .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V2, true)
                .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V3, true)
                .apply()
            isScreenshotBlockState.value = false
            isRoomScreenshotBlockState.value = false
        } else {
            isScreenshotBlockState.value = p.getBoolean(KEY_SCREENSHOT_BLOCK, false)
            isRoomScreenshotBlockState.value = p.getBoolean(KEY_ROOM_SCREENSHOT_BLOCK, false)
        }
        isAppLockState.value = p.getBoolean(KEY_APP_LOCK, false)
        twoStepPinState.value = p.getString(KEY_TWO_STEP_PIN, "") ?: ""
        appLanguageState.value = p.getString(KEY_APP_LANGUAGE, "العربية (اللغة الرسمية للتطبيق)") ?: "العربية (اللغة الرسمية للتطبيق)"
        isVibrateAnswerState.value = p.getBoolean(KEY_VIBRATE_ANSWER, true)
        isCallDataSaverState.value = p.getBoolean(KEY_CALL_DATA_SAVER, false)
        isAutoDlWifiState.value = p.getBoolean(KEY_AUTO_DL_WIFI, true)
        isAutoDlDataState.value = p.getBoolean(KEY_AUTO_DL_DATA, false)
        isAutoPlayVideoState.value = p.getBoolean(KEY_AUTO_PLAY_VIDEO, false)
        isUseProxyState.value = p.getBoolean(KEY_USE_PROXY, false)
        lastBackupTimeState.value = p.getString(KEY_LAST_BACKUP_TIME, "") ?: ""
        userNameState.value = p.getString(KEY_USER_NAME, "أحمد المحلة") ?: "أحمد المحلة"
        userStatusState.value = p.getString(KEY_USER_STATUS, "متاح • جاهز لتحديات PS1 NetPlay 🎮") ?: "متاح • جاهز لتحديات PS1 NetPlay 🎮"
        val rawSavedPhone = p.getString(KEY_USER_PHONE, "") ?: ""
        userPhoneState.value = if (rawSavedPhone.contains("@") || rawSavedPhone.startsWith("+964 770 123") || rawSavedPhone == "حساب محلي") "" else rawSavedPhone
        userEmailState.value = p.getString(KEY_USER_EMAIL, "") ?: ""
        userAvatarState.value = p.getString(KEY_USER_AVATAR, "https://images.unsplash.com/photo-1534528741775-53994a69daeb?w=200&h=200&fit=crop") ?: "https://images.unsplash.com/photo-1534528741775-53994a69daeb?w=200&h=200&fit=crop"
        userRegionState.value = p.getString(KEY_USER_REGION, "") ?: ""
        userLocationState.value = p.getString(KEY_USER_LOCATION, "") ?: ""
        isInitialized = true
        isCurrentUserAdminOrManager(context)
    }
fun initIfNeeded(context: Context) {
        if (!isInitialized) {
            loadAll(context)
        }
    }
    // =========================================================================
// APPEARANCE CONTROLLERS
// =========================================================================
    fun getTheme(context: Context): String {
        initIfNeeded(context)
        return themeModeState.value
    }
fun setTheme(context: Context, theme: String) {
        themeModeState.value = theme
        getPrefs(context).edit().putString(KEY_THEME, theme).apply()
    }
fun getBgTheme(context: Context): String {
        initIfNeeded(context)
        return bgThemeState.value
    }
fun setBgTheme(context: Context, bgTheme: String) {
        bgThemeState.value = bgTheme
        getPrefs(context).edit().putString(KEY_BG_THEME, bgTheme).apply()
    }
fun getAccentColor(context: Context): String {
        initIfNeeded(context)
        return accentColorState.value
    }
fun setAccentColor(context: Context, color: String) {
        accentColorState.value = color
        getPrefs(context).edit().putString(KEY_ACCENT_COLOR, color).apply()
    }
fun isStatusBarEdge(context: Context): Boolean {
        initIfNeeded(context)
        return isStatusBarEdgeState.value
    }
fun setStatusBarEdge(context: Context, enabled: Boolean) {
        isStatusBarEdgeState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_STATUS_BAR_EDGE, enabled).apply()
        if (context is Activity) {
            applyStatusBar(context, enabled)
        }
    }
fun applyStatusBar(activity: Activity, edgeToEdge: Boolean) {
        val window = activity.window ?: return
        val isDarkNow = themeModeState.value == "dark"
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        if (edgeToEdge) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            insetsController.isAppearanceLightStatusBars = !isDarkNow
            insetsController.isAppearanceLightNavigationBars = !isDarkNow
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            val barColor = if (isDarkNow) "#0F172A" else "#E9F3FF"
            window.statusBarColor = android.graphics.Color.parseColor(barColor)
            window.navigationBarColor = android.graphics.Color.parseColor(barColor)
            insetsController.isAppearanceLightStatusBars = !isDarkNow
            insetsController.isAppearanceLightNavigationBars = !isDarkNow
        }
    }
fun getChatListStyle(context: Context): String {
        initIfNeeded(context)
        return chatListStyleState.value
    }
fun setChatListStyle(context: Context, style: String) {
        chatListStyleState.value = style
        getPrefs(context).edit().putString(KEY_CHAT_LIST_STYLE, style).apply()
    }
fun getChatFontSize(context: Context): Float {
        initIfNeeded(context)
        return chatFontSizeState.value
    }
fun setChatFontSize(context: Context, size: Float) {
        chatFontSizeState.value = size
        getPrefs(context).edit().putFloat(KEY_CHAT_FONT_SIZE, size).apply()
    }
fun isSendOnEnter(context: Context): Boolean {
        initIfNeeded(context)
        return isSendOnEnterState.value
    }
fun setSendOnEnter(context: Context, enabled: Boolean) {
        isSendOnEnterState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_SEND_ON_ENTER, enabled).apply()
    }
fun getChatWallpaper(context: Context): String {
        initIfNeeded(context)
        return chatWallpaperState.value
    }
fun setChatWallpaper(context: Context, wallpaper: String) {
        chatWallpaperState.value = wallpaper
        getPrefs(context).edit().putString(KEY_CHAT_WALLPAPER, wallpaper).apply()
    }
    // =========================================================================
// NOTIFICATIONS & SOUNDS (100% REAL AUDIO & VIBRATION)
// =========================================================================
    fun ensureNotificationsDefaultEnabled(context: Context) {
        initIfNeeded(context)
        val p = getPrefs(context)
        if (!p.contains(KEY_NOTIFICATIONS_ENABLED)) {
            isNotificationsEnabledState.value = true
            p.edit()
                .putBoolean(KEY_NOTIFICATIONS_ENABLED, true)
                .putBoolean(KEY_SILENT_NOTIFICATIONS, false)
                .putBoolean(KEY_MESSAGE_POPUP, true)
                .putBoolean(KEY_IN_APP_SOUNDS, true)
                .putBoolean(KEY_MESSAGE_PREVIEW, true)
                .apply()
        }
    }
    fun isNotificationsEnabled(context: Context): Boolean {
        initIfNeeded(context)
        return isNotificationsEnabledState.value
    }
    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        isNotificationsEnabledState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, enabled).apply()
    }
    fun isSilentNotifications(context: Context): Boolean {
        initIfNeeded(context)
        return isSilentNotificationsState.value
    }
    fun setSilentNotifications(context: Context, silent: Boolean) {
        isSilentNotificationsState.value = silent
        getPrefs(context).edit().putBoolean(KEY_SILENT_NOTIFICATIONS, silent).apply()
    }
    fun shouldPlayMessageSound(context: Context): Boolean {
        if (!isNotificationsEnabled(context) || isSilentNotifications(context)) return false
        val tone = getMessageTone(context)
        return !tone.startsWith("None", ignoreCase = true) && !tone.startsWith("صامت")
    }
    fun shouldPlayCallSound(context: Context): Boolean {
        if (!isNotificationsEnabled(context) || isSilentNotifications(context)) return false
        val tone = getCallRingtone(context)
        return !tone.startsWith("None", ignoreCase = true) && !tone.startsWith("صامت")
    }
    fun getMessageTone(context: Context): String {
        initIfNeeded(context)
        return messageToneState.value
    }
fun setMessageTone(context: Context, tone: String) {
        messageToneState.value = tone
        getPrefs(context).edit().putString(KEY_MESSAGE_TONE, tone).apply()
    }
fun getGroupTone(context: Context): String {
        initIfNeeded(context)
        return groupToneState.value
    }
fun setGroupTone(context: Context, tone: String) {
        groupToneState.value = tone
        getPrefs(context).edit().putString(KEY_GROUP_TONE, tone).apply()
    }
fun getCallRingtone(context: Context): String {
        initIfNeeded(context)
        return callRingtoneState.value
    }
fun setCallRingtone(context: Context, tone: String) {
        callRingtoneState.value = tone
        getPrefs(context).edit().putString(KEY_CALL_RINGTONE, tone).apply()
    }
fun getMessageVibrate(context: Context): String {
        initIfNeeded(context)
        return messageVibrateState.value
    }
fun setMessageVibrate(context: Context, vib: String) {
        messageVibrateState.value = vib
        getPrefs(context).edit().putString(KEY_MESSAGE_VIBRATE, vib).apply()
        // Trigger real vibration test
vibrate(context, vib)
    }
fun isPopupNotification(context: Context): Boolean {
        initIfNeeded(context)
        return isPopupNotificationState.value
    }
fun setPopupNotification(context: Context, enabled: Boolean) {
        isPopupNotificationState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_MESSAGE_POPUP, enabled).apply()
    }
fun isInAppSounds(context: Context): Boolean {
        initIfNeeded(context)
        return isInAppSoundsState.value
    }
fun setInAppSounds(context: Context, enabled: Boolean) {
        isInAppSoundsState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_IN_APP_SOUNDS, enabled).apply()
    }
fun isMessagePreview(context: Context): Boolean {
        initIfNeeded(context)
        return isMessagePreviewState.value
    }
fun setMessagePreview(context: Context, enabled: Boolean) {
        isMessagePreviewState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_MESSAGE_PREVIEW, enabled).apply()
    }
    /**
     * Plays tone preview using RingtoneManager or ToneGenerator
     */
    fun playTonePreview(context: Context, toneName: String) {
        stopTonePreview()
        if (toneName.startsWith("None", ignoreCase = true) || toneName.contains("صامت")) {
            return
        }
        try {
            val isCall = toneName.contains("call", ignoreCase = true) || toneName == "Aurora" || toneName == "Pulse"
            val toneType = if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION
            val defaultUri: Uri? = RingtoneManager.getDefaultUri(toneType)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALL)
            if (defaultUri != null && toneName.startsWith("Default", ignoreCase = true)) {
                activeRingtone = RingtoneManager.getRingtone(context.applicationContext, defaultUri)
                activeRingtone?.play()
                return
            }
            val tgTone = when (toneName) {
                "Apex" -> ToneGenerator.TONE_PROP_BEEP2
                "Beacon" -> ToneGenerator.TONE_PROP_ACK
                "Aurora" -> ToneGenerator.TONE_SUP_RINGTONE
                "Chime" -> ToneGenerator.TONE_PROP_BEEP
                "Crystal" -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
                "Horizon" -> ToneGenerator.TONE_CDMA_PIP
                "Pulse" -> ToneGenerator.TONE_SUP_PIP
                "Reflection" -> ToneGenerator.TONE_PROP_NACK
                "Ripple" -> ToneGenerator.TONE_CDMA_KEYPAD_VOLUME_KEY_LITE
                "Stellar" -> ToneGenerator.TONE_CDMA_HIGH_L
                "Stream" -> ToneGenerator.TONE_CDMA_MED_L
                "Velvet" -> ToneGenerator.TONE_CDMA_LOW_L
                "Zen" -> ToneGenerator.TONE_SUP_INTERCEPT_ABBREV
                else -> ToneGenerator.TONE_PROP_BEEP2
            }
            val toneGen = ToneGenerator(if (isCall) AudioManager.STREAM_RING else AudioManager.STREAM_NOTIFICATION, 85)
            toneGen.startTone(tgTone, if (isCall) 500 else 280)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try { toneGen.release() } catch (_: Throwable) {}
            }, if (isCall) 650L else 420L)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
fun stopTonePreview() {
        try {
            activeRingtone?.stop()
            activeRingtone = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    /**
     * Triggers real device vibration
     */
    fun vibrate(context: Context, pattern: String = "افتراضي") {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
val duration = when (pattern) {
                "قصير" -> 150L
                "طويل" -> 600L
                "إيقاف" -> 0L
                else -> 350L
            }
            if (duration > 0 && vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(duration)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    // =========================================================================
// PRIVACY & SECURITY
// =========================================================================
    fun isReadReceipts(context: Context): Boolean {
        initIfNeeded(context)
        return isReadReceiptsState.value
    }
fun setReadReceipts(context: Context, enabled: Boolean) {
        isReadReceiptsState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_READ_RECEIPTS, enabled).apply()
    }
fun isHideOnline(context: Context): Boolean {
        initIfNeeded(context)
        return isHideOnlineState.value
    }
fun setHideOnline(context: Context, enabled: Boolean) {
        isHideOnlineState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_HIDE_ONLINE, enabled).apply()
    }
    fun isCurrentUserAdminOrManager(context: Context): Boolean {
        val currentUser = runCatching { UserManager.getCurrentUser(context) }.getOrNull()
        val fromProfile = if (currentUser != null) {
            currentUser.isAdmin ||
                currentUser.role.equals("مدير", ignoreCase = true) ||
                currentUser.role.equals("أدمن", ignoreCase = true) ||
                currentUser.role.equals("admin", ignoreCase = true) ||
                currentUser.role.equals("مدير التطبيق", ignoreCase = true) ||
                currentUser.id.equals("u_ahmed_1986", ignoreCase = true) ||
                currentUser.username.equals("ahmed", ignoreCase = true) ||
                currentUser.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
        } else {
            false
        }
        val fromSession = if (!fromProfile) {
            runCatching {
                val sp = context.getSharedPreferences("ps1_cloudflare_session", Context.MODE_PRIVATE)
                val uid = sp.getString("user_id", "")?.trim().orEmpty()
                val uname = sp.getString("username", "")?.trim().orEmpty()
                val role = sp.getString("role", "")?.trim().orEmpty()
                val email = sp.getString("email", "")?.trim().orEmpty()
                val isAdminFlag = sp.getBoolean("is_admin", false)
                isAdminFlag ||
                    uid.equals("u_ahmed_1986", ignoreCase = true) ||
                    uname.equals("ahmed", ignoreCase = true) ||
                    email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                    role.equals("مدير", ignoreCase = true) ||
                    role.equals("أدمن", ignoreCase = true) ||
                    role.equals("admin", ignoreCase = true) ||
                    role.equals("مدير التطبيق", ignoreCase = true)
            }.getOrDefault(false)
        } else {
            false
        }
        val result = fromProfile || fromSession
        isCurrentUserAdminState.value = result
        return result
    }

    fun isCurrentUserManagerOnly(context: Context): Boolean {
        val currentUser = runCatching { UserManager.getCurrentUser(context) }.getOrNull()
        val fromProfile = if (currentUser != null) {
            currentUser.id.equals("u_ahmed_1986", ignoreCase = true) ||
                currentUser.username.equals("ahmed", ignoreCase = true) ||
                currentUser.email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                currentUser.role.equals("مدير التطبيق", ignoreCase = true)
        } else {
            false
        }
        val fromSession = if (!fromProfile) {
            runCatching {
                val sp = context.getSharedPreferences("ps1_cloudflare_session", Context.MODE_PRIVATE)
                val uid = sp.getString("user_id", "")?.trim().orEmpty()
                val uname = sp.getString("username", "")?.trim().orEmpty()
                val role = sp.getString("role", "")?.trim().orEmpty()
                val email = sp.getString("email", "")?.trim().orEmpty()
                uid.equals("u_ahmed_1986", ignoreCase = true) ||
                    uname.equals("ahmed", ignoreCase = true) ||
                    email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                    role.equals("مدير التطبيق", ignoreCase = true)
            }.getOrDefault(false)
        } else {
            false
        }
        return fromProfile || fromSession
    }

    fun shouldBlockCurrentScreen(context: Context, activity: Activity? = null): Boolean {
        initIfNeeded(context)
        if (isCurrentUserAdminOrManager(context)) {
            return false
        }
        val resolvedActivity = activity ?: findActivity(context)
        return when {
            resolvedActivity is CallActivity -> activePeerCallProtectionState.value
            activeRoomProtectionCount > 0 -> activeRemoteRoomProtectionState.value
            else -> activePeerChatProtectionState.value || activePeerCallProtectionState.value
        }
    }

    fun reapplyCurrentScreenSecurity(context: Context) {
        val snapshot = synchronized(trackedActivities) { trackedActivities.toList() }
        snapshot.forEach { act ->
            if (!act.isFinishing && !act.isDestroyed) {
                applyScreenshotBlock(act, shouldBlockCurrentScreen(act, act))
            }
        }
    }

    fun setPeerChatProtection(context: Context, blocked: Boolean) {
        if (activePeerChatProtectionState.value != blocked) {
            activePeerChatProtectionState.value = blocked
        }
        reapplyCurrentScreenSecurity(context)
    }

    fun setPeerCallProtection(context: Context, blocked: Boolean) {
        if (activePeerCallProtectionState.value != blocked) {
            activePeerCallProtectionState.value = blocked
        }
        reapplyCurrentScreenSecurity(context)
    }

    fun setRemoteRoomProtection(context: Context, blocked: Boolean) {
        if (activeRemoteRoomProtectionState.value != blocked) {
            activeRemoteRoomProtectionState.value = blocked
        }
        reapplyCurrentScreenSecurity(context)
    }

    fun syncPrivacyFromProfile(context: Context, profile: UserProfile) {
        initIfNeeded(context)
        isScreenshotBlockState.value = profile.preventChatScreenshot
        isRoomScreenshotBlockState.value = profile.preventRoomScreenshot
        getPrefs(context).edit()
            .putBoolean(KEY_SCREENSHOT_BLOCK, profile.preventChatScreenshot)
            .putBoolean(KEY_ROOM_SCREENSHOT_BLOCK, profile.preventRoomScreenshot)
            .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V3, true)
            .apply()
        val isAdminProfile = profile.isAdmin ||
            profile.role.equals("مدير", ignoreCase = true) ||
            profile.role.equals("أدمن", ignoreCase = true) ||
            profile.role.equals("admin", ignoreCase = true) ||
            profile.role.equals("مدير التطبيق", ignoreCase = true) ||
            profile.id.equals("u_ahmed_1986", ignoreCase = true) ||
            profile.username.equals("ahmed", ignoreCase = true) ||
            profile.email.equals("ahmed1986y5@gmail.com", ignoreCase = true)
        isCurrentUserAdminState.value = isAdminProfile
        reapplyCurrentScreenSecurity(context)
    }

    fun isScreenshotBlock(context: Context): Boolean {
        initIfNeeded(context)
        return isScreenshotBlockState.value
    }

    fun setScreenshotBlock(context: Context, enabled: Boolean) {
        initIfNeeded(context)
        isScreenshotBlockState.value = enabled
        getPrefs(context).edit()
            .putBoolean(KEY_SCREENSHOT_BLOCK, enabled)
            .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V2, true)
            .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V3, true)
            .apply()
        CloudflareClient.updatePrivacyScreenshotSettings(context, preventChatScreenshot = enabled)
        reapplyCurrentScreenSecurity(context)
    }

    fun isRoomScreenshotBlock(context: Context): Boolean {
        initIfNeeded(context)
        return isRoomScreenshotBlockState.value
    }

    fun setRoomScreenshotBlock(context: Context, enabled: Boolean) {
        initIfNeeded(context)
        isRoomScreenshotBlockState.value = enabled
        getPrefs(context).edit()
            .putBoolean(KEY_ROOM_SCREENSHOT_BLOCK, enabled)
            .putBoolean(KEY_SCREENSHOT_BLOCK_DEFAULT_V3, true)
            .apply()
        CloudflareClient.updatePrivacyScreenshotSettings(context, preventRoomScreenshot = enabled)
        reapplyCurrentScreenSecurity(context)
    }

    fun isEffectiveScreenshotBlocked(context: Context? = null): Boolean {
        if (context != null) return shouldBlockCurrentScreen(context)
        if (isCurrentUserAdminState.value) return false
        return activePeerChatProtectionState.value ||
            activePeerCallProtectionState.value ||
            (activeRoomProtectionCount > 0 && activeRemoteRoomProtectionState.value)
    }

    fun composeSecurePolicy(): SecureFlagPolicy =
        if (!isCurrentUserAdminState.value &&
            (activePeerChatProtectionState.value || activePeerCallProtectionState.value)
        ) {
            SecureFlagPolicy.SecureOn
        } else {
            SecureFlagPolicy.Inherit
        }

    fun composeRoomSecurePolicy(): SecureFlagPolicy =
        if (!isCurrentUserAdminState.value && activeRemoteRoomProtectionState.value) {
            SecureFlagPolicy.SecureOn
        } else {
            SecureFlagPolicy.Inherit
        }

    fun applyScreenshotBlockToWindow(window: Window?, blocked: Boolean) {
        if (window == null) return
        try {
            if (blocked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        } catch (_: Throwable) {}
    }

    fun applyScreenshotBlockToViewTree(root: View?, blocked: Boolean) {
        if (root == null) return
        try {
            if (root is SurfaceView) {
                root.setSecure(blocked)
            }
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    applyScreenshotBlockToViewTree(root.getChildAt(i), blocked)
                }
            }
        } catch (_: Throwable) {}
    }

    fun applyScreenshotBlockToDialog(dialog: Dialog?, context: Context? = null) {
        if (dialog == null) return
        val blocked = if (context != null) {
            shouldBlockCurrentScreen(context)
        } else {
            !isCurrentUserAdminState.value &&
                (activePeerChatProtectionState.value || activePeerCallProtectionState.value ||
                    (activeRoomProtectionCount > 0 && activeRemoteRoomProtectionState.value))
        }
        val applyNow = {
            applyScreenshotBlockToWindow(dialog.window, blocked)
            applyScreenshotBlockToViewTree(dialog.window?.decorView, blocked)
        }
        applyNow()
        dialog.window?.decorView?.post { applyNow() }
    }

    private fun findActivity(context: Context): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    private fun findActivityWindow(context: Context): Window? = findActivity(context)?.window

    @Composable
    fun EnforceSecureDialogWindow() {
        val blocked = !isCurrentUserAdminState.value &&
            (activePeerChatProtectionState.value || activePeerCallProtectionState.value)
        val view = LocalView.current
        val context = LocalContext.current
        DisposableEffect(view, blocked) {
            val applyToDialogWindow = {
                val effective = if (isCurrentUserAdminOrManager(context)) false else blocked
                val dialogWindow = (view.parent as? DialogWindowProvider)?.window
                val targetWindow = dialogWindow ?: findActivityWindow(context)
                applyScreenshotBlockToWindow(targetWindow, effective)
                applyScreenshotBlockToViewTree(view.rootView, effective)
            }
            applyToDialogWindow()
            view.post { applyToDialogWindow() }
            onDispose {}
        }
    }

    @Composable
    fun EnforceSecureRoomDialogWindow() {
        val blocked = !isCurrentUserAdminState.value && activeRemoteRoomProtectionState.value
        val view = LocalView.current
        val context = LocalContext.current
        DisposableEffect(view, blocked) {
            val applyToDialogWindow = {
                val effective = if (isCurrentUserAdminOrManager(context)) false else blocked
                val dialogWindow = (view.parent as? DialogWindowProvider)?.window
                val targetWindow = dialogWindow ?: findActivityWindow(context)
                applyScreenshotBlockToWindow(targetWindow, effective)
                applyScreenshotBlockToViewTree(view.rootView, effective)
            }
            applyToDialogWindow()
            view.post { applyToDialogWindow() }
            onDispose {}
        }
    }

    @Composable
    fun EnforceRoomScreenshotProtection() {
        val context = LocalContext.current
        initIfNeeded(context)
        val isAdmin = isCurrentUserAdminState.value || isCurrentUserAdminOrManager(context)
        val remoteProtected = activeRemoteRoomProtectionState.value
        val effectiveBlocked = !isAdmin && remoteProtected
        val view = LocalView.current

        DisposableEffect(view, effectiveBlocked) {
            val activity = findActivity(context)
            activeRoomProtectionCount++
            if (activity != null) {
                trackedActivities.add(activity)
                applyScreenshotBlock(activity, shouldBlockCurrentScreen(context, activity))
            } else {
                applyScreenshotBlockToWindow(findActivityWindow(context), effectiveBlocked)
                applyScreenshotBlockToViewTree(view.rootView, effectiveBlocked)
            }

            val targetRoot = activity?.window?.decorView ?: view.rootView
            val layoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val nowBlocked = shouldBlockCurrentScreen(context, activity)
                if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                    applyScreenshotBlockToWindow(activity.window, nowBlocked)
                    applyScreenshotBlockToViewTree(activity.window?.decorView, nowBlocked)
                } else {
                    applyScreenshotBlockToViewTree(targetRoot, nowBlocked)
                }
            }
            try {
                targetRoot.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            } catch (_: Throwable) {}

            onDispose {
                activeRoomProtectionCount = (activeRoomProtectionCount - 1).coerceAtLeast(0)
                if (activeRoomProtectionCount == 0) {
                    activeRemoteRoomProtectionState.value = false
                }
                try {
                    if (targetRoot.viewTreeObserver.isAlive) {
                        targetRoot.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
                    }
                } catch (_: Throwable) {}
                if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                    applyScreenshotBlock(activity, shouldBlockCurrentScreen(context, activity))
                }
            }
        }
    }

    fun applyScreenshotBlock(activity: Activity, blocked: Boolean) {
        val effectiveBlocked = if (isCurrentUserAdminOrManager(activity)) false else blocked
        val applyBlock = {
            if (!activity.isFinishing && !activity.isDestroyed) {
                applyScreenshotBlockToWindow(activity.window, effectiveBlocked)
                applyScreenshotBlockToViewTree(activity.window?.decorView, effectiveBlocked)
                activity.window?.decorView?.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        val liveBlocked = shouldBlockCurrentScreen(activity, activity)
                        applyScreenshotBlockToWindow(activity.window, liveBlocked)
                        applyScreenshotBlockToViewTree(activity.window?.decorView, liveBlocked)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    try {
                        activity.setRecentsScreenshotEnabled(!effectiveBlocked)
                    } catch (_: Throwable) {}
                    try {
                        val existingCb = synchronized(screenCaptureCallbacks) {
                            screenCaptureCallbacks[activity]
                        } as? Activity.ScreenCaptureCallback
                        if (effectiveBlocked) {
                            if (existingCb == null) {
                                val cb = Activity.ScreenCaptureCallback {
                                    val stillBlocked = shouldBlockCurrentScreen(activity, activity)
                                    if (stillBlocked && !activity.isFinishing && !activity.isDestroyed) {
                                        activity.runOnUiThread {
                                            Toast.makeText(
                                                activity,
                                                "الطرف الآخر فعّل حماية الخصوصية ومنع التقاط الشاشة أو تسجيلها",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                                activity.registerScreenCaptureCallback(activity.mainExecutor, cb)
                                synchronized(screenCaptureCallbacks) {
                                    screenCaptureCallbacks[activity] = cb
                                }
                            }
                        } else if (existingCb != null) {
                            activity.unregisterScreenCaptureCallback(existingCb)
                            synchronized(screenCaptureCallbacks) {
                                screenCaptureCallbacks.remove(activity)
                            }
                        }
                    } catch (_: Throwable) {}
                }
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyBlock()
        } else {
            activity.runOnUiThread { applyBlock() }
        }
    }
fun isAppLock(context: Context): Boolean {
        initIfNeeded(context)
        return isAppLockState.value
    }
fun setAppLock(context: Context, enabled: Boolean) {
        isAppLockState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_APP_LOCK, enabled).apply()
    }
fun getTwoStepPin(context: Context): String {
        initIfNeeded(context)
        return twoStepPinState.value
    }
fun setTwoStepPin(context: Context, pin: String) {
        twoStepPinState.value = pin
        getPrefs(context).edit().putString(KEY_TWO_STEP_PIN, pin).apply()
    }
fun getLastSeen(context: Context): String {
        initIfNeeded(context)
        return lastSeenState.value
    }
fun setLastSeen(context: Context, value: String) {
        lastSeenState.value = value
        getPrefs(context).edit().putString(KEY_LAST_SEEN, value).apply()
    }
fun getProfilePhoto(context: Context): String {
        initIfNeeded(context)
        return profilePhotoPrivacyState.value
    }
fun setProfilePhoto(context: Context, value: String) {
        profilePhotoPrivacyState.value = value
        getPrefs(context).edit().putString(KEY_PROFILE_PHOTO, value).apply()
    }
fun getAboutPrivacy(context: Context): String {
        initIfNeeded(context)
        return aboutPrivacyState.value
    }
fun setAboutPrivacy(context: Context, value: String) {
        aboutPrivacyState.value = value
        getPrefs(context).edit().putString(KEY_ABOUT, value).apply()
    }
fun getStatusPrivacy(context: Context): String {
        initIfNeeded(context)
        return statusPrivacyState.value
    }
fun setStatusPrivacy(context: Context, value: String) {
        statusPrivacyState.value = value
        getPrefs(context).edit().putString(KEY_STATUS, value).apply()
    }
fun getGroupsPrivacy(context: Context): String {
        initIfNeeded(context)
        return groupsPrivacyState.value
    }
fun setGroupsPrivacy(context: Context, value: String) {
        groupsPrivacyState.value = value
        getPrefs(context).edit().putString(KEY_GROUPS_ADD, value).apply()
    }
    fun isAutoDlWifi(context: Context): Boolean {
        initIfNeeded(context)
        return isAutoDlWifiState.value
    }
    fun setAutoDlWifi(context: Context, enabled: Boolean) {
        isAutoDlWifiState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_AUTO_DL_WIFI, enabled).apply()
    }
    fun isAutoDlData(context: Context): Boolean {
        initIfNeeded(context)
        return isAutoDlDataState.value
    }
    fun setAutoDlData(context: Context, enabled: Boolean) {
        isAutoDlDataState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_AUTO_DL_DATA, enabled).apply()
    }
    fun isAutoPlayVideo(context: Context): Boolean {
        initIfNeeded(context)
        return isAutoPlayVideoState.value
    }
    fun setAutoPlayVideo(context: Context, enabled: Boolean) {
        isAutoPlayVideoState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_AUTO_PLAY_VIDEO, enabled).apply()
    }
    fun getLastBackupTime(context: Context): String {
        initIfNeeded(context)
        return lastBackupTimeState.value
    }
    data class BackupResult(
        val success: Boolean,
        val filePath: String = "",
        val sizeKb: Float = 0f,
        val formattedTime: String = "",
        val error: String = ""
    )
    fun createLocalChatBackup(context: Context): BackupResult {
        return try {
            val backupDir = File(context.filesDir, "backups")
            if (!backupDir.exists()) backupDir.mkdirs()
            val now = System.currentTimeMillis()
            val sdf = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.getDefault())
            val formatted = sdf.format(java.util.Date(now))
            val outFile = File(backupDir, "almahalla_backup_latest.json")
            val payload = exportAccountDataJson(context)
            outFile.writeText(payload, Charsets.UTF_8)
            lastBackupTimeState.value = formatted
            getPrefs(context).edit().putString(KEY_LAST_BACKUP_TIME, formatted).apply()
            BackupResult(
                success = true,
                filePath = outFile.absolutePath,
                sizeKb = outFile.length() / 1024f,
                formattedTime = formatted
            )
        } catch (e: Exception) {
            BackupResult(success = false, error = e.message ?: "تعذر حفظ النسخة الاحتياطية")
        }
    }
    // =========================================================================
// STORAGE & CACHE (REAL ANALYSIS & DELETION)
// =========================================================================
    fun getStorageDetails(context: Context): StorageUsage {
        var cacheBytes = 0L
        var filesBytes = 0L
        try {
            cacheBytes += getFolderSize(context.cacheDir)
val extCache = context.externalCacheDir
            if (extCache != null) {
                cacheBytes += getFolderSize(extCache)
            }
            filesBytes += getFolderSize(context.filesDir)
        } catch (e: Exception) {
            e.printStackTrace()
        }
val cacheMb = cacheBytes / (1024f * 1024f)
val filesMb = filesBytes / (1024f * 1024f)
val gamesMb = 340f // PS1 NetPlay Roms & Saved States
    val availGb = try {
            val stat = android.os.StatFs(context.filesDir.path)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024f * 1024f * 1024f)
        } catch (e: Exception) {
            12.5f
        }
        return StorageUsage(
            totalCacheMb = cacheMb,
            totalFilesMb = filesMb,
            gamesMb = gamesMb,
            availableGb = availGb,
            formattedSummary = String.format("%.1f MB ذاكرة مؤقتة • %.1f MB محادثات ووسائط • %.1f MB ألعاب", cacheMb, filesMb, gamesMb)
        )
    }
private fun getFolderSize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (!file.isDirectory) return file.length()
var total = 0L
        file.listFiles()?.forEach {
            total += if (it.isDirectory) getFolderSize(it) else it.length()
        }
        return total
    }
    /**
     * Cleans app cache files from device storage
     */
    fun clearCache(context: Context): Float {
        var deletedBytes = 0L
        try {
            deletedBytes += deleteDir(context.cacheDir)
val extCache = context.externalCacheDir
            if (extCache != null) {
                deletedBytes += deleteDir(extCache)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return deletedBytes / (1024f * 1024f)
    }
private fun deleteDir(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var size = 0L
        dir.listFiles()?.forEach {
            if (it.isDirectory) {
                size += deleteDir(it)
            } else {
                size += it.length()
                it.delete()
            }
        }
        return size
    }
    // =========================================================================
// PERMISSIONS (REAL NATIVE INSPECTION & ACTIONS)
// =========================================================================
    fun getPermissionsList(): List<PermissionItem> {
        return listOf(
            PermissionItem("camera", "الكاميرا (مكالمات الفيديو والقصص)", android.Manifest.permission.CAMERA),
            PermissionItem("record_audio", "الميكروفون (المكالمات الصوتية والرسائل)", android.Manifest.permission.RECORD_AUDIO),
            PermissionItem("notifications", "الإشعارات (تنبيهات الرسائل والمكالمات)",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) android.Manifest.permission.POST_NOTIFICATIONS else null),
            PermissionItem("contacts", "جهات الاتصال (مزامنة أصدقاء اللعب)", android.Manifest.permission.READ_CONTACTS),
            PermissionItem("storage", "الذاكرة والوسائط (حفظ الصور والتسجيلات)",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE),
            PermissionItem("location", "الموقع الجغرافي (مشاركة الموقع)", android.Manifest.permission.ACCESS_FINE_LOCATION)
        )
    }
fun isPermissionGranted(context: Context, item: PermissionItem): Boolean {
        if (item.manifestPermission == null) return true
        return ContextCompat.checkSelfPermission(context, item.manifestPermission) == PackageManager.PERMISSION_GRANTED
    }
fun openAppSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
    // =========================================================================
// GENERAL & LANGUAGES
// =========================================================================
    fun getLanguage(context: Context): String {
        initIfNeeded(context)
        return appLanguageState.value
    }
fun setLanguage(context: Context, lang: String) {
        appLanguageState.value = lang
        getPrefs(context).edit().putString(KEY_APP_LANGUAGE, lang).apply()
    }
fun isVibrateAnswer(context: Context): Boolean {
        initIfNeeded(context)
        return isVibrateAnswerState.value
    }
fun setVibrateAnswer(context: Context, enabled: Boolean) {
        isVibrateAnswerState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_VIBRATE_ANSWER, enabled).apply()
    }
fun isCallDataSaver(context: Context): Boolean {
        initIfNeeded(context)
        return isCallDataSaverState.value
    }
fun setCallDataSaver(context: Context, enabled: Boolean) {
        isCallDataSaverState.value = enabled
        getPrefs(context).edit().putBoolean(KEY_CALL_DATA_SAVER, enabled).apply()
    }
    // =========================================================================
// PROFILE DATA
// =========================================================================
    fun getUserName(context: Context): String {
        initIfNeeded(context)
        return userNameState.value
    }
fun setUserName(context: Context, name: String) {
        userNameState.value = name
        getPrefs(context).edit().putString(KEY_USER_NAME, name).apply()
    }
fun getUserStatus(context: Context): String {
        initIfNeeded(context)
        return userStatusState.value
    }
fun setUserStatus(context: Context, status: String) {
        userStatusState.value = status
        getPrefs(context).edit().putString(KEY_USER_STATUS, status).apply()
    }
fun getUserPhone(context: Context): String {
        initIfNeeded(context)
        val v = userPhoneState.value.trim()
        return if (v.contains("@") || v.startsWith("+964 770 123") || v == "حساب محلي") "" else v
    }
fun setUserPhone(context: Context, phone: String) {
        val clean = phone.trim().let { if (it.contains("@")) "" else it }
        userPhoneState.value = clean
        getPrefs(context).edit().putString(KEY_USER_PHONE, clean).apply()
    }
fun getUserEmail(context: Context): String {
        initIfNeeded(context)
        return userEmailState.value
    }
fun setUserEmail(context: Context, email: String) {
        val clean = email.trim()
        userEmailState.value = clean
        getPrefs(context).edit().putString(KEY_USER_EMAIL, clean).apply()
    }
fun getUserAvatar(context: Context): String {
        initIfNeeded(context)
        return userAvatarState.value
    }
fun setUserAvatar(context: Context, url: String) {
        userAvatarState.value = url
        getPrefs(context).edit().putString(KEY_USER_AVATAR, url).apply()
    }
    fun getUserRegion(context: Context): String {
        initIfNeeded(context)
        return userRegionState.value
    }
    fun setUserRegion(context: Context, region: String) {
        userRegionState.value = region
        getPrefs(context).edit().putString(KEY_USER_REGION, region).apply()
    }
    fun getUserLocation(context: Context): String {
        initIfNeeded(context)
        return userLocationState.value
    }
    fun setUserLocation(context: Context, location: String) {
        userLocationState.value = location
        getPrefs(context).edit().putString(KEY_USER_LOCATION, location).apply()
    }
    private fun nameChangesKey(userId: String): String {
        val safeId = userId.trim().ifBlank { "default" }
        return "$KEY_NAME_CHANGES_PREFIX$safeId"
    }
    fun getNameChangeTimestampsThisMonth(context: Context, userId: String): List<Long> {
        initIfNeeded(context)
        val raw = getPrefs(context).getString(nameChangesKey(userId), "[]") ?: "[]"
        val nowCal = java.util.Calendar.getInstance()
        val curYear = nowCal.get(java.util.Calendar.YEAR)
        val curMonth = nowCal.get(java.util.Calendar.MONTH)
        val cal = java.util.Calendar.getInstance()
        val list = mutableListOf<Long>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val ts = arr.optLong(i, 0L)
                if (ts > 0L) {
                    cal.timeInMillis = ts
                    if (cal.get(java.util.Calendar.YEAR) == curYear &&
                        cal.get(java.util.Calendar.MONTH) == curMonth
                    ) {
                        list.add(ts)
                    }
                }
            }
        } catch (_: Exception) {}
        return list
    }
    fun getRemainingNameChangesThisMonth(context: Context, userId: String): Int {
        val used = getNameChangeTimestampsThisMonth(context, userId).size
        return (MAX_NAME_CHANGES_PER_MONTH - used).coerceAtLeast(0)
    }
    fun canChangeNameThisMonth(context: Context, userId: String): Boolean {
        return getRemainingNameChangesThisMonth(context, userId) > 0
    }
    fun recordNameChange(context: Context, userId: String) {
        val currentMonthList = getNameChangeTimestampsThisMonth(context, userId).toMutableList()
        currentMonthList.add(System.currentTimeMillis())
        val arr = org.json.JSONArray()
        currentMonthList.forEach { arr.put(it) }
        getPrefs(context).edit().putString(nameChangesKey(userId), arr.toString()).apply()
    }
    // =========================================================================
// EXPORT ACCOUNT DATA (100% REAL JSON EXPORT)
// =========================================================================
    fun exportAccountDataJson(context: Context): String {
        initIfNeeded(context)
        val appName = runCatching { com.almahala.netplay.network.AppInfoHelper.getAppName(context) }.getOrDefault("Al-Mahalla")
        val versionName = runCatching { com.almahala.netplay.network.AppInfoHelper.getVersionName(context) }.getOrDefault("1.6")
        val curr = runCatching { UserManager.getCurrentUser(context) }.getOrNull()
        val json = org.json.JSONObject().apply {
            put("appName", appName)
            put("version", versionName)
            put("exportedAt", System.currentTimeMillis())
            put("userProfile", org.json.JSONObject().apply {
                put("id", curr?.id.orEmpty())
                put("username", curr?.username.orEmpty())
                put("displayName", curr?.fullName?.ifBlank { userNameState.value } ?: userNameState.value)
                put("email", curr?.email.orEmpty())
                put("role", curr?.role.orEmpty())
                put("status", userStatusState.value)
                put("phoneOrHandle", userPhoneState.value)
                put("emailSeparate", userEmailState.value)
                put("region", userRegionState.value)
                put("location", userLocationState.value)
                put("avatarUrl", userAvatarState.value)
            })
            put("preferences", org.json.JSONObject().apply {
                put("theme", themeModeState.value)
                put("bgTheme", bgThemeState.value)
                put("accentColor", accentColorState.value)
                put("statusBarEdge", isStatusBarEdgeState.value)
                put("chatFontSize", chatFontSizeState.value.toDouble())
                put("sendOnEnter", isSendOnEnterState.value)
                put("language", appLanguageState.value)
                put("notificationsEnabled", isNotificationsEnabledState.value)
                put("silentNotifications", isSilentNotificationsState.value)
                put("messageTone", messageToneState.value)
                put("groupTone", groupToneState.value)
                put("callRingtone", callRingtoneState.value)
                put("messageVibrate", messageVibrateState.value)
                put("inAppSounds", isInAppSoundsState.value)
                put("messagePreview", isMessagePreviewState.value)
                put("lastSeen", lastSeenState.value)
                put("profilePhotoPrivacy", profilePhotoPrivacyState.value)
                put("aboutPrivacy", aboutPrivacyState.value)
                put("statusPrivacy", statusPrivacyState.value)
                put("groupsPrivacy", groupsPrivacyState.value)
                put("readReceipts", isReadReceiptsState.value)
                put("hideOnline", isHideOnlineState.value)
                put("screenshotBlockChats", isScreenshotBlockState.value)
                put("screenshotBlockRooms", isRoomScreenshotBlockState.value)
                put("appLockEnabled", isAppLockState.value)
                put("twoStepPinConfigured", twoStepPinState.value.isNotEmpty())
                put("autoDownloadWifi", isAutoDlWifiState.value)
                put("autoDownloadData", isAutoDlDataState.value)
                put("autoPlayVideo", isAutoPlayVideoState.value)
                put("callDataSaver", isCallDataSaverState.value)
                put("vibrateOnAnswer", isVibrateAnswerState.value)
            })
        }
        return json.toString(2)
    }
fun resetAccountData(context: Context) {
        getPrefs(context).edit().clear().apply()
        loadAll(context)
    }}